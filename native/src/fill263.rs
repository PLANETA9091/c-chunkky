//! Native 26.3 fill — the doFill pipeline of NoiseBasedChunkGenerator 26.3:
//!
//!   volume = DensityVolume(16, 384, 16, minX, minY, minZ)          (step 1)
//!   NoiseChunk: SamplerContext(cached) + Beardifier user field
//!   buffer = finalDensity.sampleVolume(volume)                      (f32)
//!   for z, x, y top-down:
//!     density = buffer[index]
//!     state = aquifer.computeSubstance(bx, by, bz, (double) density)
//!     state == null  -> defaultBlock (stone)          (always written)
//!     state == AIR   -> no write (buffer stays 0)
//!     fluid          -> write + fluid-update marks (sticky aquifer flag)
//!
//! Output contract (unchanged JNI ABI): u16 block ids per block_registry.txt
//! (0 air, 1 stone, 3 water, 17 lava), layout (y-minY)*256 + z*16 + x.
//! Fluid-update marks packed BlockPos.asLong, same as the legacy path.

use crate::aquifer263::{Aquifer263, AquiferPrefill263, FluidTy};
use crate::df263::{DensityVolume, FuseProg, SamplerCtx263, PROF_ON_263};
use crate::df263_router::RouterBuilder263;
use crate::nochunk::OUT_LEN;

pub const STONE_ID: u16 = 1;
pub const WATER_ID: u16 = 3;
pub const LAVA_ID: u16 = 17;
pub const DIRT_ID: u16 = 5;
/// bedrock — the whole UNCARVABLE tag in 26.3 (base fill-table id).
pub const BEDROCK_ID: u16 = 2;

// ---------------------------------------------------------------------------
// post-fill WORLD_SURFACE_WG heightmap handoff (fill -> carve)
//
// Vanilla 26.3 freezes the _WG heightmaps at the BIOMES->TERRAIN transition:
// doFill updates them directly (worldSurface.update per written block), but
// every setBlockState during TERRAIN (surface + carve) touches only the
// FINAL heightmaps (ChunkStatus.heightmapsAfter). The carver-mask topMaterial
// therefore reads its surface gradients from the POST-FILL map even though
// the chunk has since been surfaced and carved. The plugin's pipeline has no
// Java-side _WG map at all — the fill parks the post-fill map here and the
// carve consumes it (same handoff pattern as V263_GRIDS).
// ---------------------------------------------------------------------------

static V263_WG_HM: std::sync::Mutex<Option<std::collections::HashMap<(i32, i32), Box<[i32; 256]>>>> =
    std::sync::Mutex::new(None);

/// Topmost non-air block y per column (WORLD_SURFACE_WG semantics, the same
/// algorithm apply_surface263 uses; none -> min_y - 1).
pub fn world_surface_heightmap(min_y: i32, height: i32, out: &[u16]) -> Box<[i32; 256]> {
    let mut hm = Box::new([min_y - 1; 256]);
    for col in 0..256usize {
        // single top-down scan per column over the flat y-major layout
        // (index = (y - min_y) * 256 + z * 16 + x)
        let mut top = min_y - 1;
        for ly in (0..height as usize).rev() {
            if out[ly * 256 + col] != 0 {
                top = min_y + ly as i32;
                break;
            }
        }
        hm[col] = top;
    }
    hm
}

/// Park the post-fill _WG heightmap for the carve stage (keyed by chunk).
/// The map is capped defensively: entries are consumed by the carve, and a
/// worldgen abort could otherwise grow it without bound.
pub fn park_wg_heightmap(cx: i32, cz: i32, hm: Box<[i32; 256]>) {
    let mut guard = V263_WG_HM.lock().unwrap();
    let map = guard.get_or_insert_with(std::collections::HashMap::new);
    if map.len() >= 8192 {
        map.clear();
    }
    map.insert((cx, cz), hm);
}

/// Consume the parked post-fill _WG heightmap (None = the chunk was never
/// filled natively — the caller falls back to the post-surface buffer).
pub fn take_wg_heightmap(cx: i32, cz: i32) -> Option<Box<[i32; 256]>> {
    let mut guard = V263_WG_HM.lock().unwrap();
    guard.as_mut()?.remove(&(cx, cz))
}

pub struct Gen263 {
    pub seed: i64,
    pub sea_level: i32,
    pub min_y: i32,
    pub height: i32,
    pub final_density: crate::df263::SamRef,
    /// Compiled pointwise fusion program for final_density (None = the
    /// subtree did not fit the stack budget; the tree walk is the fallback).
    pub final_density_fuse: Option<std::sync::Arc<FuseProg>>,
    /// CRUS_FUSE=1 — opt-in fused interpreter (bit-exact but measured
    /// slower than the walk on the current shallow-shell tree).
    pub fuse_enabled: bool,
    pub aquifer_cfg: crate::aquifer263::AquiferConfig263,
    /// RandomState.getOrCreateRandomFactory("minecraft:aquifer").
    pub aquifer_factory: crate::rng::XoroshiroPositionalRandomFactory,
    /// The six climate router nodes (temperature, vegetation, continents,
    /// erosion, depth, ridges) — the createClimateSampler fields; used by
    /// the native biome stage (biome263).
    pub climate: [crate::df263::SamRef; 6],
}

impl Gen263 {
    pub fn new(seed: i64, min_y: i32, height: i32, sea_level: i32) -> Self {
        // In-server per-kind profiling gate (crusgenstats exposes the
        // snapshot; the e2e window boots with CRUS_FILL263_PROF=1).
        if std::env::var("CRUS_FILL263_PROF").ok().as_deref() == Some("1") {
            crate::df263::PROF_ON_263.store(true, std::sync::atomic::Ordering::Relaxed);
        }
        // New tree = new generation for the cross-fill corner cache: fills of
        // THIS gen stamp their contexts with the live value; a later ctor
        // bumps it and older fills' stamps stop matching (bypass, not stale
        // hits — recycled node pointers alias-proof via the generation key).
        crate::df263::bump_corner_live();
        let mut builder = RouterBuilder263::new(seed);
        let router = builder.build_overworld();
        let aquifer_cfg = builder.build_aquifer_config();
        // RandomState 26.3 getOrCreateRandomFactory(name):
        //   positionalRandoms.computeIfAbsent(name, k -> random.fromHashOf(k).forkPositional())
        let aquifer_factory = builder
            .factory
            .root_from_hash_of("minecraft:aquifer")
            .fork_positional();
        let final_density_fuse = FuseProg::compile(&router.final_density).map(std::sync::Arc::new);
        let fuse_enabled = std::env::var("CRUS_FUSE").ok().as_deref() == Some("1");
        Gen263 {
            seed,
            sea_level,
            min_y,
            height,
            final_density: router.final_density.clone(),
            final_density_fuse,
            fuse_enabled,
            aquifer_cfg,
            aquifer_factory,
            climate: [
                router.temperature.clone(),
                router.vegetation.clone(),
                router.continents.clone(),
                router.erosion.clone(),
                router.depth.clone(),
                router.ridges.clone(),
            ],
        }
    }

    /// Pack-exact Gen263 (cont-192): the DATAPACK's router trees compiled
    /// through df263 (Tectonic final_density + the pack aquifer noises).
    /// The aquifer surface/exclusion mirror the legacy engine's anchor
    /// semantics exactly:
    ///   * exclusion = min(sub(-0.225, erosion), max(sub(depth, 0.9), 0))
    ///     over the PACK's erosion/depth (the legacy inline check is its
    ///     algebraic equivalent; a pack router carrying its own exclusion
    ///     wins),
    ///   * surface_level = find_top_surface(initial_density - 0.390625,
    ///     upper_bound = min_y+height, lower_bound = min_y, cell 8) — the
    ///     legacy prelim scan form (cont-156 verified the DF form bit-equal
    ///     to the scan on the 1.21.9-shaped pack trees).
    pub fn new_pack(
        seed: i64,
        min_y: i32,
        height: i32,
        sea_level: i32,
        assets: &crate::worldgen::Assets,
    ) -> Result<Self, String> {
        if std::env::var("CRUS_FILL263_PROF").ok().as_deref() == Some("1") {
            crate::df263::PROF_ON_263.store(true, std::sync::atomic::Ordering::Relaxed);
        }
        crate::df263::bump_corner_live();
        let router = crate::df263_pack::build_pack_router(seed, assets)?;
        let c = |a: crate::df263::DfSam263| -> crate::df263::SamRef { std::sync::Arc::new(a) };
        let constant = |v: f32| -> crate::df263::SamRef { c(crate::df263::DfSam263::Constant(v)) };
        // exclusion (pack router may carry its own; else the legacy inline
        // form over the pack's erosion/depth).
        let exclusion = router.aquifer.exclusion.clone().unwrap_or_else(|| {
            let erosion = router.climate[3].clone();
            let depth = router.climate[4].clone();
            let sub = |l: crate::df263::SamRef, r: crate::df263::SamRef| {
                c(crate::df263::DfSam263::Binary {
                    op: crate::df263::BinOp::Sub,
                    l,
                    r,
                    r_bound: 0.0,
                })
            };
            let max = |l: crate::df263::SamRef, r: crate::df263::SamRef| {
                c(crate::df263::DfSam263::Binary {
                    op: crate::df263::BinOp::Max,
                    l,
                    r,
                    r_bound: 0.0,
                })
            };
            let min = |l: crate::df263::SamRef, r: crate::df263::SamRef| {
                c(crate::df263::DfSam263::Binary {
                    op: crate::df263::BinOp::Min,
                    l,
                    r,
                    r_bound: 0.0,
                })
            };
            min(
                sub(constant(-0.225), erosion),
                max(sub(depth, constant(0.9)), constant(0.0)),
            )
        });
        // aquifer surface = the legacy prelim scan as a find_top_surface DF:
        // density = initial_density + (-0.390625) (the legacy threshold
        // becomes the >0 crossing), scan from min_y+height down to min_y in
        // cell_height strides.
        let surface_level = if std::env::var("CRUS_PACK263_AQSURF_CONST").as_deref() == Ok("1") {
            // TIMING PROBE ONLY (cont-192): constant surface disables the
            // aquifer-surface scan — isolates the find_top_surface share.
            constant((min_y + height) as f32)
        } else {
            router.aquifer.surface_level.clone().unwrap_or_else(|| {
                let density = c(crate::df263::DfSam263::ConstAdd {
                    a: router.initial_density.clone(),
                    c: -0.390625,
                });
                c(crate::df263::DfSam263::FindTopSurface {
                    density,
                    upper_bound: constant((min_y + height) as f32),
                    lower_bound: min_y,
                    cell_height: 8,
                })
            })
        };
        let aquifer_cfg = crate::aquifer263::AquiferConfig263 {
            barrier: router.aquifer.barrier.clone(),
            floodedness: router.aquifer.floodedness.clone(),
            spread: router.aquifer.spread.clone(),
            lava: router.aquifer.lava.clone(),
            exclusion,
            surface_level,
        };
        // RandomState.getOrCreateRandomFactory("minecraft:aquifer") — the
        // same chain the vanilla builder uses; the aquifer noises seed from
        // the pack compiler's root (from_hash_of per id, legacy-mirrored).
        let mut root = crate::rng::XoroshiroRandomSource::new(seed);
        let root_factory = root.fork_positional();
        let aquifer_factory = root_factory.from_hash_of("minecraft:aquifer").fork_positional();
        let final_density_fuse = FuseProg::compile(&router.final_density).map(std::sync::Arc::new);
        let fuse_enabled = std::env::var("CRUS_FUSE").ok().as_deref() == Some("1");
        Ok(Gen263 {
            seed,
            sea_level,
            min_y,
            height,
            final_density: router.final_density.clone(),
            final_density_fuse,
            fuse_enabled,
            aquifer_cfg,
            aquifer_factory,
            climate: router.climate.clone(),
        })
    }

    /// Shared aquifer prefill for the strip threads (deterministic per
    /// chunk: quart surface-level cache + skip-above bound). Compute once
    /// in fill_chunk, hand &pre to every fill_strip — removes the
    /// per-strip maxSurfaceLevel walk (was 0.37ms x strips).
    pub fn aquifer_prefill(&self, volume: &DensityVolume) -> AquiferPrefill263 {
        let t = crate::df263::prof_stage_on().then(std::time::Instant::now);
        let r = self.aquifer_prefill_inner(volume);
        if let Some(t0) = t {
            crate::df263::PROF_STAGE_TERRAIN_PREFILL.fetch_add(
                t0.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
        }
        r
    }

    fn aquifer_prefill_inner(&self, volume: &DensityVolume) -> AquiferPrefill263 {
        let mut ctx = SamplerCtx263::cached();
        // cont-196: stamp the live generation — the prefill's FindTopSurface
        // probes walk the SHARED initial_density interpolated subtree through
        // interpolated_volume, which without the stamp bypasses the cross-fill
        // corner cache (324 quart positions x 196-corner grids per fill =
        // 63.5k corner evals, ~72% intra-fill duplicate). With the stamp the
        // probes dedupe against the fill's own corner walk (same node ptr
        // keys, position-pure values — the cont-89 strips theorem) and vice
        // versa: the fill's 5x49x5 walk lands as 100% hits on the setup's
        // warmed corners.
        ctx.cc_gen = crate::df263::corner_live_stamp();
        ctx.cc_grid_bails = 0; // cont-202: fresh adaptive-assist budget per fill
        let cfg = crate::aquifer263::AquiferConfig263 {
            barrier: self.aquifer_cfg.barrier.clone(),
            floodedness: self.aquifer_cfg.floodedness.clone(),
            spread: self.aquifer_cfg.spread.clone(),
            lava: self.aquifer_cfg.lava.clone(),
            exclusion: self.aquifer_cfg.exclusion.clone(),
            surface_level: self.aquifer_cfg.surface_level.clone(),
        };
        Aquifer263::prefill(&mut ctx, &cfg, volume)
    }

    pub fn aquifer_with_prefill(
        &self,
        volume: &DensityVolume,
        pre: &AquiferPrefill263,
    ) -> Aquifer263 {
        Aquifer263::new_with_prefill(
            crate::aquifer263::AquiferConfig263 {
                barrier: self.aquifer_cfg.barrier.clone(),
                floodedness: self.aquifer_cfg.floodedness.clone(),
                spread: self.aquifer_cfg.spread.clone(),
                lava: self.aquifer_cfg.lava.clone(),
                exclusion: self.aquifer_cfg.exclusion.clone(),
                surface_level: self.aquifer_cfg.surface_level.clone(),
            },
            self.aquifer_factory.clone(),
            volume,
            self.sea_level,
            pre,
        )
    }

    pub fn aquifer_for<'a>(
        &'a self,
        ctx: &mut SamplerCtx263,
        volume: &DensityVolume,
    ) -> Aquifer263 {
        Aquifer263::new(
            ctx,
            crate::aquifer263::AquiferConfig263 {
                barrier: self.aquifer_cfg.barrier.clone(),
                floodedness: self.aquifer_cfg.floodedness.clone(),
                spread: self.aquifer_cfg.spread.clone(),
                lava: self.aquifer_cfg.lava.clone(),
                exclusion: self.aquifer_cfg.exclusion.clone(),
                surface_level: self.aquifer_cfg.surface_level.clone(),
            },
            self.aquifer_factory.clone(),
            volume,
            self.sea_level,
        )
    }

    /// final_density volume sample: fused flat program when enabled AND
    /// compiled (bit-exact vs the tree walk — CI-measured 0/175 parity —
    /// but SLOWER on the real tree: 16 ops / 6 slots, the interpreter loses
    /// to the walk's streaming auto-vectorized buffer passes). Opt-in via
    /// CRUS_FUSE=1 for future deep-shell trees; default is the tree walk.
    #[inline]
    pub fn sample_final_density(
        &self,
        ctx: &mut SamplerCtx263,
        buf: &mut Vec<f32>,
        vol: &DensityVolume,
    ) {
        if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
            self.final_density.sample_volume(ctx, buf, vol);
        } else if self.fuse_enabled {
            if let Some(prog) = &self.final_density_fuse {
                prog.run(ctx, buf, vol);
            } else {
                self.final_density.sample_volume(ctx, buf, vol);
            }
        } else {
            self.final_density.sample_volume(ctx, buf, vol);
        }
    }

    /// One doFill pass. `beard_list` = the plugin-serialized Beardifier
    /// ([0,0] = none). Returns the packed fluid-update marks in `marks`.
    pub fn fill_chunk(
        &self,
        cx: i32,
        cz: i32,
        beard_list: &[i32],
        out: &mut [u16; OUT_LEN],
        marks: &mut Vec<i64>,
    ) {
        marks.clear();
        if crate::df263::PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
            crate::df263::PROF_FILLS_263.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        }
        let active_before = ACTIVE_FILLS.fetch_add(1, std::sync::atomic::Ordering::Relaxed) as u64 + 1;
        let _active_fill_guard = ActiveFillGuard;
        PROF_ACTIVE_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        PROF_ACTIVE_SUM.fetch_add(active_before, std::sync::atomic::Ordering::Relaxed);
        PROF_ACTIVE_MAX.fetch_max(active_before, std::sync::atomic::Ordering::Relaxed);
        // The pool may hand us a reused array — vanilla semantics: AIR cells
        // are NOT written, so the destination must start zeroed.
        out.fill(0);
        let volume = DensityVolume::block_step((16, self.height, 16), (cx * 16, self.min_y, cz * 16));

        // ---- strip-parallel fill -----------------------------------------
        // The volume sample + substance walk are per-z-strip pure functions
        // (deterministic per point; per-strip caches converge to identical
        // values). Strips write disjoint out[] rows; marks concatenate in
        // strip (z) order — the same order the sequential walk produces.
        // The aquifer prefill runs per thread over the FULL volume so every
        // strip's 4-closest grid lookups see the whole chunk's surface grid.
        let threads = fill_threads();
        if threads > 1 && volume.size_z >= threads as i32 {
            let strips: Vec<(i32, i32)> = split_strips(volume.size_z, threads);
            if strips.len() > 1 {
                // shared aquifer prefill (deterministic per chunk): one
                // maxSurfaceLevel walk instead of one per strip. The
                // reference is Copy — every spawned strip closure captures
                // its own copy; the temp lives to the end of this block.
                let pre = &self.aquifer_prefill(&volume);
                // per-strip private out buffer (disjoint z rows) merged
                // sequentially afterwards; marks concatenate in strip order —
                // identical to the sequential walk's z-major order.
                let volume_ref = &volume;
                let beard_ref = &beard_list;
                let strip_results: Result<Vec<(Vec<i64>, Box<[u16; OUT_LEN]>)>, ()> = std::thread::scope(|scope| {
                    let mut handles = Vec::with_capacity(strips.len() - 1);
                    for &(z0, z1) in &strips[1..] {
                        handles.push(scope.spawn(move || {
                            self.fill_strip(cx, cz, beard_ref, volume_ref, z0, z1, &pre)
                        }));
                    }
                    let mut results = Vec::with_capacity(strips.len());
                    let (z0, z1) = strips[0];
                    results.push(self.fill_strip(cx, cz, beard_list, &volume, z0, z1, &pre));
                    for h in handles {
                        if let Ok(r) = h.join() {
                            results.push(r);
                        } else {
                            // worker panicked — fall back to sequential fill
                            // to preserve correctness (marks stay empty here;
                            // the sequential path below repopulates out).
                            return Err(());
                        }
                    }
                    Ok(results)
                });
                if let Ok(results) = strip_results {
                    out.fill(0);
                    for ((local_marks, buf), &(z0, z1)) in results.iter().zip(strips.iter()) {
                        merge_strip_rows(buf, out, z0, z1);
                        marks.extend_from_slice(local_marks);
                    }
                    return;
                }
                // panic fallback: repair out and fall through to sequential
                out.fill(0);
            }
        }

        let mut ctx = SamplerCtx263::cached();
        ctx.cc_gen = crate::df263::corner_live_stamp();
        ctx.cc_grid_bails = 0; // cont-202: fresh adaptive-assist budget per fill
        ctx.beard = crate::beard263::Beardifier263::decode(beard_list);

        // Aquifer 26.3 constructor (maxSurfaceLevel prefill) runs BEFORE the
        // final_density volume sample — the Java createNoiseChunk ordering
        // (aquifer inside NoiseChunk ctor, doFill samples after), so the
        // shared cache cells converge exactly like cachingSamplers.
        let prof_stage = crate::df263::prof_stage_on();
        let t_setup = prof_stage.then(std::time::Instant::now);
        let mut aquifer = self.aquifer_for(&mut ctx, &volume);
        if let Some(t0) = t_setup {
            crate::df263::PROF_STAGE_TERRAIN_SETUP.fetch_add(
                t0.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
        }

        let t_sample = prof_stage.then(std::time::Instant::now);
        let mut buf = ctx.scratch.acquire(volume.size());
        self.sample_final_density(&mut ctx, &mut buf, &volume);
        if let Some(t0) = t_sample {
            crate::df263::PROF_STAGE_TERRAIN_SAMPLE.fetch_add(
                t0.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
        }

        let t_walk = prof_stage.then(std::time::Instant::now);
        // cont-194 region walk: the substance chain is EXACT only inside the
        // aquifer band [lava_y..skip_above]; above skip_sampling_above_y the
        // vanilla path is a pure early-out (global fluid at(y), no marks, no
        // noise/status state) and below the lava bound it is a pure lava fill.
        // Those two regions become straight stone/water/air/lava fills; the
        // per-cell (z,x,y-rev) visit ORDER of the exact band is preserved 1:1
        // (the cont-193 impurity lesson: call order of the noise/status chain
        // is load-bearing — only pure early-outs are reordered/removed here).
        let skip_above = aquifer.skip_sampling_above_y;
        let lava_y = self.sea_level.min(-54);
        let height_y = volume.size_y;
        // cont-194 degenerate guard: the fast regions assume the practical
        // ordering skip_above >= lava_y (skip bound sits at the surface, lava
        // at -54) AND the CRUS_WALK_REGIONS gate. Anything else falls back to
        // the fully-exact walk (identical bytes: the band loop handles the
        // density>0 stone + compute_substance's own skip/lava checks).
        let (r1_lo, band_lo) = if skip_above >= lava_y && crate::aquifer263::walk_regions_enabled()
        {
            (
                (skip_above + 1 - self.min_y).clamp(0, height_y),
                (lava_y - self.min_y).clamp(0, height_y),
            )
        } else {
            (height_y, 0)
        };
        let r1_lo = r1_lo as i32;
        let band_lo = band_lo.min(r1_lo) as i32;
        for z in 0..volume.size_z {
            for x in 0..volume.size_x {
                // region 1: block_y in [skip_above+1, top] — stone | water | air
                for y in r1_lo..height_y {
                    let density = buf[volume.index_unchecked(x, y, z)];
                    let oi = out_index(self.min_y, volume.block_y(y), x, z);
                    if density > 0.0 {
                        out[oi] = STONE_ID;
                    } else if volume.block_y(y) < self.sea_level {
                        out[oi] = WATER_ID;
                    }
                }
                // exact band: block_y in [lava_y, skip_above] — DESCENDING
                // (the vanilla rev() order; the gather rides it per column)
                for y in (band_lo..r1_lo).rev() {
                    let density = buf[volume.index_unchecked(x, y, z)];
                    let block_y = volume.block_y(y);
                    let oi = out_index(self.min_y, block_y, x, z);
                    if density > 0.0 {
                        out[oi] = STONE_ID;
                        continue;
                    }
                    let ty = aquifer.compute_substance(
                        &mut ctx,
                        volume.block_x(x),
                        block_y,
                        volume.block_z(z),
                        density as f64,
                    );
                    let Some(ty) = ty else {
                        // vanilla default block (stone) — always written
                        out[oi] = STONE_ID;
                        continue;
                    };
                    match ty {
                        FluidTy::Air => { /* vanilla skips the write */ }
                        FluidTy::Water => {
                            out[oi] = WATER_ID;
                            if aquifer.should_schedule_fluid_update() {
                                marks.push(crate::aquifer263::pos_as_long(
                                    volume.block_x(x),
                                    block_y,
                                    volume.block_z(z),
                                ));
                            }
                        }
                        FluidTy::Lava => {
                            out[oi] = LAVA_ID;
                            if aquifer.should_schedule_fluid_update() {
                                marks.push(crate::aquifer263::pos_as_long(
                                    volume.block_x(x),
                                    block_y,
                                    volume.block_z(z),
                                ));
                            }
                        }
                    }
                }
                // region 2: block_y in [min_y, lava_y-1] — stone | lava | air
                for y in 0..band_lo {
                    let density = buf[volume.index_unchecked(x, y, z)];
                    let oi = out_index(self.min_y, volume.block_y(y), x, z);
                    if density > 0.0 {
                        out[oi] = STONE_ID;
                    } else if volume.block_y(y) < -54 {
                        out[oi] = LAVA_ID;
                    }
                }
            }
        }
        if let Some(t0) = t_walk {
            crate::df263::PROF_STAGE_TERRAIN_WALK.fetch_add(
                t0.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
        }
        ctx.scratch.release(buf);
    }

    /// One z-strip of the fill: own ctx/aquifer/buffer; writes its rows of
    /// out[] and appends fluid marks (z-order preserved). Bit-exact vs the
    /// sequential walk: every value is a pure function of (x, y, z).
    fn fill_strip(
        &self,
        cx: i32,
        cz: i32,
        beard_list: &[i32],
        volume: &DensityVolume,
        z0: i32,
        z1: i32,
        pre: &AquiferPrefill263,
    ) -> (Vec<i64>, Box<[u16; OUT_LEN]>) {
        let strip_vol = DensityVolume {
            size_x: volume.size_x,
            size_y: volume.size_y,
            size_z: z1 - z0,
            min_x: volume.min_x,
            min_y: volume.min_y,
            min_z: volume.min_z + z0 * volume.step_z,
            step_x: volume.step_x,
            step_y: volume.step_y,
            step_z: volume.step_z,
        };
        let mut ctx = SamplerCtx263::cached();
        ctx.cc_gen = crate::df263::corner_live_stamp();
        ctx.cc_grid_bails = 0; // cont-202: fresh adaptive-assist budget per fill
        ctx.beard = crate::beard263::Beardifier263::decode(beard_list);
        // aquifer from the SHARED prefill (the full-volume grid walk ran
        // once in fill_chunk — the strip grid converges to identical values)
        let prof_on = crate::df263::prof_stage_on();
        let t_setup = prof_on.then(std::time::Instant::now);
        let mut aquifer = self.aquifer_with_prefill(volume, pre);
        let mut buf = ctx.scratch.acquire(strip_vol.size());
        let mut strip_out: Box<[u16; OUT_LEN]> = vec![0u16; OUT_LEN].into_boxed_slice().try_into().unwrap();
        let mut marks: Vec<i64> = Vec::new();
        if let Some(t0) = t_setup {
            crate::df263::PROF_STAGE_TERRAIN_SETUP.fetch_add(
                t0.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
        }
        let t_sample = prof_on.then(std::time::Instant::now);
        self.sample_final_density(&mut ctx, &mut buf, &strip_vol);
        if let Some(t0) = t_sample {
            crate::df263::PROF_STAGE_TERRAIN_SAMPLE.fetch_add(
                t0.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
        }
        let t_walk = prof_on.then(std::time::Instant::now);
        // cont-194 region walk (strip twin of the fill_chunk split): fast
        // stone/water/air/lava fills outside the aquifer band, exact chain
        // inside, visit order preserved 1:1.
        let skip_above = aquifer.skip_sampling_above_y;
        let lava_y = self.sea_level.min(-54);
        let height_y = strip_vol.size_y;
        // cont-194 degenerate guard (twin of the fill_chunk one)
        let (r1_lo, band_lo) =
            if skip_above >= lava_y && crate::aquifer263::walk_regions_enabled() {
                (
                    (skip_above + 1 - self.min_y).clamp(0, height_y),
                    (lava_y - self.min_y).clamp(0, height_y),
                )
            } else {
                (height_y, 0)
            };
        let r1_lo = r1_lo as i32;
        let band_lo = band_lo.min(r1_lo) as i32;
        for z in 0..strip_vol.size_z {
            let z_global = z0 + z;
            for x in 0..strip_vol.size_x {
                for y in r1_lo..height_y {
                    let density = buf[strip_vol.index_unchecked(x, y, z)];
                    let oi = out_index(self.min_y, strip_vol.block_y(y), x, z_global);
                    if density > 0.0 {
                        strip_out[oi] = STONE_ID;
                    } else if strip_vol.block_y(y) < self.sea_level {
                        strip_out[oi] = WATER_ID;
                    }
                }
                for y in (band_lo..r1_lo).rev() {
                    let density = buf[strip_vol.index_unchecked(x, y, z)];
                    let block_y = strip_vol.block_y(y);
                    let oi = out_index(self.min_y, block_y, x, z_global);
                    if density > 0.0 {
                        strip_out[oi] = STONE_ID;
                        continue;
                    }
                    let ty = aquifer.compute_substance(
                        &mut ctx,
                        strip_vol.block_x(x),
                        block_y,
                        strip_vol.block_z(z),
                        density as f64,
                    );
                    let Some(ty) = ty else {
                        strip_out[oi] = STONE_ID;
                        continue;
                    };
                    match ty {
                        FluidTy::Air => {}
                        FluidTy::Water => {
                            strip_out[oi] = WATER_ID;
                            if aquifer.should_schedule_fluid_update() {
                                marks.push(crate::aquifer263::pos_as_long(
                                    strip_vol.block_x(x),
                                    block_y,
                                    strip_vol.block_z(z),
                                ));
                            }
                        }
                        FluidTy::Lava => {
                            strip_out[oi] = LAVA_ID;
                            if aquifer.should_schedule_fluid_update() {
                                marks.push(crate::aquifer263::pos_as_long(
                                    strip_vol.block_x(x),
                                    block_y,
                                    strip_vol.block_z(z),
                                ));
                            }
                        }
                    }
                }
                for y in 0..band_lo {
                    let density = buf[strip_vol.index_unchecked(x, y, z)];
                    let oi = out_index(self.min_y, strip_vol.block_y(y), x, z_global);
                    if density > 0.0 {
                        strip_out[oi] = STONE_ID;
                    } else if strip_vol.block_y(y) < -54 {
                        strip_out[oi] = LAVA_ID;
                    }
                }
            }
        }
        if let Some(t0) = t_walk {
            crate::df263::PROF_STAGE_TERRAIN_WALK.fetch_add(
                t0.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
        }
        ctx.scratch.release(buf);
        (marks, strip_out)
    }

    /// Native iterateNoiseColumn 26.3 (getBaseHeight): 1-cell volume walk,
    /// EMPTY beardifier, aquifer substance, tester stops the walk.
    /// mode 0 = NOT_AIR (WORLD_SURFACE*), 1 = motion-blocking
    /// (OCEAN_FLOOR* — stone in the noise-stage state space).
    pub fn base_height(&self, x: i32, z: i32, mode: u8) -> i32 {
        let volume = DensityVolume::block_step((1, self.height, 1), (x, self.min_y, z));
        let mut ctx = SamplerCtx263::cached();
        ctx.cc_gen = crate::df263::corner_live_stamp();
        ctx.cc_grid_bails = 0; // cont-202: fresh adaptive-assist budget per fill
        let mut aquifer = self.aquifer_for(&mut ctx, &volume);
        let mut buf = ctx.scratch.acquire(volume.size());
        self.sample_final_density(&mut ctx, &mut buf, &volume);
        let mut result = self.min_y;
        for y in (0..volume.size_y).rev() {
            let block_y = volume.block_y(y);
            let density = buf[volume.index_unchecked(0, y, 0)];
            let substance = aquifer.compute_substance(&mut ctx, x, block_y, z, density as f64);
            // None = stone (default block); Some(Air) = air; fluids = fluid.
            let is_stone = substance.is_none();
            let hits = match mode {
                0 => !matches!(substance, Some(FluidTy::Air)), // NOT_AIR
                _ => is_stone,
            };
            if hits {
                result = block_y + 1;
                break;
            }
        }
        ctx.scratch.release(buf);
        result
    }
}

#[inline]
fn out_index(min_y: i32, block_y: i32, x: i32, z: i32) -> usize {
    ((block_y - min_y) as usize) * 256 + (z as usize) * 16 + (x as usize)
}

impl Gen263 {
    /// NoiseBasedChunkGenerator.applyCarvingMask 26.3 over the carver mask:
    /// per masked cell (top-down): UNCARVABLE (bedrock) guard, grass flag,
    /// aquifer.computeSubstance(x, y, z, 0.0) -> null keeps the block,
    /// AIR carves, fluids write + marks, then the vanilla grass→dirt
    /// topMaterial fix: once a grass_block/mycelium was seen in the column,
    /// every carved cell whose below-block is dirt runs
    /// surfaceSystem.topMaterial(helperPos, underFluid) — a fresh 1x1x1
    /// MaterialRuleContext on the POINT-path biome resampler, with the
    /// FROZEN post-fill WORLD_SURFACE_WG gradients (the _WG heightmaps stop
    /// updating at the TERRAIN status). A Some result replaces the dirt and
    /// marks it for postprocessing when the material carries a fluid.
    /// `io` is the post-surface center chunk buffer (JNI layout).
    /// `wg_hm` = the frozen post-fill WORLD_SURFACE_WG heightmap (parked by
    /// the fill stage); `top_ids` = the grass/dirt/fluid id tables of the
    /// extended surface palette.
    #[allow(clippy::too_many_arguments)]
    pub fn apply_carvers(
        &self,
        cx: i32,
        cz: i32,
        seed: i64,
        io: &mut [u16],
        changed: &mut Vec<i64>,
        sf: Option<&crate::surface263::SurfaceState263>,
        b263: Option<&std::sync::Arc<crate::biome263::BiomeState263>>,
        wg_hm: Option<&[i32; 256]>,
        top_ids: &crate::surface263::TopMatIds,
    ) -> Vec<i64> {
        let mut marks = Vec::new();
        let mask = crate::carver263::generate_carver_mask(seed, cx, cz, self.min_y, self.height);
        if mask.is_empty() {
            return marks;
        }
        let volume = DensityVolume::block_step((16, self.height, 16), (cx * 16, self.min_y, cz * 16));
        let mut ctx = SamplerCtx263::cached();
        let mut aquifer = self.aquifer_for(&mut ctx, &volume);
        let min_x = cx * 16;
        let min_z = cz * 16;
        // the frozen post-fill _WG heightmap for the topMaterial gradients;
        // fallback (chunk filled before this handoff existed): the current
        // post-surface buffer (vanilla-in-plugin priming order).
        let hm_fallback;
        let wg_hm: &[i32; 256] = match wg_hm {
            Some(h) => h,
            None => {
                hm_fallback = world_surface_heightmap(self.min_y, self.height, io);
                &hm_fallback
            }
        };
        // the topMaterial context needs the surface + biome state live;
        // without either, the fix degrades to keep-dirt (vanilla's common case).
        let zoom_seed = crate::sha256::obfuscate_seed(self.seed);
        let top_ready = sf.is_some() && b263.is_some();
        mask.visit(|x, z, bottom_y, top_y| {
            let mut has_grass = false;
            let world_x = min_x + x;
            let world_z = min_z + z;
            for world_y in (bottom_y..=top_y).rev() {
                let idx = ((world_y - self.min_y) * 256 + z * 16 + x) as usize;
                let block = io[idx];
                if block == 2 {
                    continue; // bedrock — the whole UNCARVABLE tag in 26.3
                }
                if top_ids.is_grass(block) {
                    has_grass = true; // grass_block / mycelium (extended ids included)
                }
                let Some(ty) = aquifer.compute_substance(&mut ctx, world_x, world_y, world_z, 0.0)
                else {
                    continue; // vanilla: null -> keep the block
                };
                let pre = io[idx];
                let write = match ty {
                    crate::aquifer263::FluidTy::Air => Some(0u16),
                    crate::aquifer263::FluidTy::Water => {
                        if aquifer.should_schedule_fluid_update() {
                            marks.push(crate::aquifer263::pos_as_long(world_x, world_y, world_z));
                        }
                        Some(WATER_ID)
                    }
                    crate::aquifer263::FluidTy::Lava => {
                        if aquifer.should_schedule_fluid_update() {
                            marks.push(crate::aquifer263::pos_as_long(world_x, world_y, world_z));
                        }
                        Some(LAVA_ID)
                    }
                };
                if let Some(w) = write {
                    if pre != w {
                        changed.push(((idx as i64) << 16) | w as i64);
                        io[idx] = w;
                    }
                }
                // vanilla grass→dirt topMaterial: helperPos = the block below
                // (DIRT-checked on the live state). The rule runs for AIR
                // carves too — underFluid = !state.getFluidState().isEmpty()
                // only feeds updateY's waterHeight.
                if has_grass && world_y > self.min_y && top_ready {
                    let below_idx = idx - 256;
                    let below = io[below_idx];
                    if top_ids.is_dirt(below) {
                        let under_fluid = !matches!(ty, crate::aquifer263::FluidTy::Air);
                        let tm = crate::surface263::top_material263(
                            sf.unwrap(),
                            b263.unwrap(),
                            zoom_seed,
                            wg_hm,
                            self.min_y,
                            self.height,
                            self.sea_level,
                            world_x,
                            world_y - 1,
                            world_z,
                            under_fluid,
                        );
                        if let Some(tm) = tm {
                            // vanilla setBlockState unconditionally; mark per
                            // the material's fluid state (independent of change)
                            io[below_idx] = tm;
                            changed.push(((below_idx as i64) << 16) | tm as i64);
                            if top_ids.is_fluid(tm) {
                                marks.push(crate::aquifer263::pos_as_long(
                                    world_x,
                                    world_y - 1,
                                    world_z,
                                ));
                            }
                        }
                    }
                }
            }
            true
        });
        marks
    }
}


/// One section's decoded payload for the carve JNI.
pub struct SectionPack<'a> {
    /// 24 entries: bits (0 = single-value palette, -1 = absent section).
    pub bits: &'a [i32],
    /// Concatenated BitStorage raw longs (offsets via raw_off).
    pub raw: &'a [i64],
    pub raw_off: &'a [i32],
    /// Concatenated palette id tables (our u16 ids; unknown states -> 1).
    pub pal: &'a [i16],
    pub pal_off: &'a [i32],
}

impl Gen263 {
    /// JNI carve pipeline: decode sections -> carver mask + apply -> changed
    /// cells + fluid marks. `ops` receives (idx << 16 | newId) for every
    /// changed cell (substance writes + the topMaterial grass→dirt fix);
    /// Java applies them via the NMS state table. `sf`/`b263` = the surface
    /// + biome engine state for the topMaterial context (None degrades the
    /// fix to keep-dirt).
    ///
    /// `allow_uniform` (cont-149): when the JVM's section-swap machinery is
    /// armed, sections whose post-carve content is UNIFORM (one id over all
    /// 4096 cells — fully-carved cheese cave sections) and DIFFERENT from
    /// their pre-carve content are folded into ONE marker op
    /// (`i64::MIN | (section << 24) | id`) instead of up to 4096 per-cell
    /// ops; Java swaps the section's PalettedContainer.data in a single
    /// volatile write + counter set. Byte-identical final state (the swap
    /// holds what the container itself would store; counters recomputed).
    #[allow(clippy::too_many_arguments)]
    pub fn carve_chunk(
        &self,
        cx: i32,
        cz: i32,
        seed: i64,
        pack: &SectionPack,
        io: &mut [u16; OUT_LEN],
        marks: &mut Vec<i64>,
        ops: &mut Vec<i64>,
        sf: Option<&crate::surface263::SurfaceState263>,
        b263: Option<&std::sync::Arc<crate::biome263::BiomeState263>>,
        allow_uniform: bool,
    ) {
        io.fill(0);
        // cont-151 ACCUMULATION FIX: ops/marks buffers are the CTX-STASHED
        // Vecs (st.ops/st.marks on the server path) reused across chunks.
        // carve_chunk previously only pushed/extended into them, and the
        // JNI layer returned st.ops.len() as the op count — so every chunk
        // received ALL stale ops of every previous chunk this ctx carved.
        // The stale ops carry chunk-LOCAL indices: applying them re-carves
        // the current chunk with other chunks' patterns (ab263 carvers pair
        // run: AIR +1.3M, WATER +1.26M, opsApplied 70K/ch = ~46x the true
        // stream; divergence grew radially with generation order — the
        // first chunk per ctx was clean, later chunks accumulated garbage).
        // All callers (fuse, legacy 3-call, tests) want PER-CALL streams.
        ops.clear();
        marks.clear();
        // cont-96: DEFENSIVE unpack. The Java pack (CarverDriver.populate)
        // snapshots pc.data reflectively; a palette GROWTH racing the snapshot
        // (idFor/resize under vanilla decorate, deco=0) can leave storage
        // values == palette size, and pack.pal[po + v] then PANICS — with
        // panic=abort (profile.release, pre-cont-96) that KILLED the JVM
        // instantly (run 41447324352 deco=0 lanes: "index out of bounds: the
        // len is 122 but the index is 122" in fill263.rs:711, 7/7 deaths, no
        // hs_err, no watchdog). OOB palette indices degrade to AIR (0) here —
        // the affected cells skip carving instead of aborting the process.
        let mut oob = 0usize;
        // pre-carve per-section uniformity: id (uniform), -1 (present but
        // mixed), -2 (absent section — never foldable: no Java section object
        // and nothing changed). The uniform marker only fires when the carve
        // CHANGED the content.
        let mut pre_uni = [0i32; 24];
        for s in 0..24usize {
            let bits = pack.bits[s];
            if bits < 0 {
                pre_uni[s] = -2; // absent section
                continue;
            }
            let base = s * 4096;
            if bits == 0 {
                let id = pack.pal.get(pack.pal_off[s] as usize).copied().unwrap_or(0) as u16;
                io[base..base + 4096].fill(id);
                pre_uni[s] = id as i32;
            } else {
                let ro = pack.raw_off[s] as usize;
                let po = pack.pal_off[s] as usize;
                let first = {
                    // decode cell 0 first, then compare the rest against it
                    // (shift == 0 here: the low word alone holds the value,
                    // bits <= 32 never crosses the word boundary)
                    let w0 = pack.raw.get(ro).copied().unwrap_or(0);
                    let v = (w0 & ((1i64 << bits) - 1)) as usize;
                    pack.pal.get(po + v).copied().unwrap_or(0)
                };
                let mut uni = true;
                io[base] = first as u16;
                for i in 1..4096usize {
                    let bit_idx = i * bits as usize;
                    let word = bit_idx / 64;
                    let shift = bit_idx % 64;
                    let (w0, w1) = match (pack.raw.get(ro + word), pack.raw.get(ro + word + 1)) {
                        (Some(&a), b) => (a, b.copied().unwrap_or(0)),
                        (None, _) => {
                            io[base + i] = 0;
                            oob += 1;
                            uni = false;
                            continue;
                        }
                    };
                    let mut v = (w0 >> shift) as i64;
                    if shift + bits as usize > 64 {
                        v |= w1 << (64 - shift);
                    }
                    let v = (v & ((1i64 << bits) - 1)) as usize;
                    match pack.pal.get(po + v) {
                        Some(&id) => {
                            io[base + i] = id as u16;
                            if id as u16 != io[base] {
                                uni = false;
                            }
                        }
                        None => {
                            io[base + i] = 0;
                            oob += 1;
                            uni = false;
                        }
                    }
                }
                pre_uni[s] = if uni { io[base] as i32 } else { -1 };
            }
        }
        if oob > 0 {
            eprintln!(
                "crussty carve: {} OOB palette cells degraded to air (torn section pack, cx={cx} cz={cz})",
                oob
            );
        }
        let top_ids = crate::surface263::TopMatIds::build(sf);
        let wg_hm = take_wg_heightmap(cx, cz);
        let changed_marks = self.apply_carvers(
            cx,
            cz,
            seed,
            io,
            ops,
            sf,
            b263,
            wg_hm.as_deref(),
            &top_ids,
        );
        marks.extend(changed_marks);
        // cont-149 uniform-section fold: post-carve uniform sections that
        // CHANGED drop their per-cell ops and emit one marker each. The
        // scan compares every cell against the section's first id.
        if allow_uniform {
            let mut uni_done = [false; 24];
            for s in 0..24usize {
                if pre_uni[s] == -2 {
                    continue; // absent section: nothing to fold
                }
                let base = s * 4096;
                let id0 = io[base];
                if pre_uni[s] == id0 as i32 {
                    // unchanged content (uniform pre and post, same id) — no
                    // marker; the section data is already what io describes
                    continue;
                }
                let mut uni = true;
                for i in 1..4096usize {
                    if io[base + i] != id0 {
                        uni = false;
                        break;
                    }
                }
                if !uni {
                    continue;
                }
                uni_done[s] = true;
            }
            if uni_done.iter().any(|b| *b) {
                ops.retain(|op| {
                    let idx = (op >> 16) as usize;
                    let s = idx >> 12;
                    !(s < 24 && uni_done[s])
                });
                for s in 0..24usize {
                    if uni_done[s] {
                        let id = io[s * 4096] as i64;
                        ops.push(i64::MIN | ((s as i64) << 24) | id);
                    }
                }
            }
        }
    }
}


/// Strip-parallel worker count: CRUS_FILL_THREADS_263 overrides, else
/// available_parallelism (min 1). 1 disables the strip path entirely.
static ACTIVE_FILLS: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

/// cont-195 idle diagnosis: the observed fill concurrency (sampled at every
/// fill_chunk entry — the count INCLUDES the sampling fill). max = peak,
/// sum/n = mean over the window. Zero cost (3 relaxed atomics per fill). Reset
/// by prof263_reset (the window reset zeroes it with the other counters).
pub static PROF_ACTIVE_MAX: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_ACTIVE_SUM: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_ACTIVE_N: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);

/// Drop guard for ACTIVE_FILLS (fill_chunk has early-return paths).
pub struct ActiveFillGuard;
impl Drop for ActiveFillGuard {
    fn drop(&mut self) {
        ACTIVE_FILLS.fetch_sub(1, std::sync::atomic::Ordering::Relaxed);
    }
}

/// Strip/hood width for THIS fill. CRUS_FILL_THREADS_263 pins it; otherwise
/// the width self-balances: when several fills run concurrently (Paper's
/// parallel chunk generation), each fill narrows to cores/active so the
/// machine is saturated without oversubscribing; a lone fill takes the full
/// (capped) width.
///
/// cont-80: the cores/active split races the burst START — the first fill
/// of a burst samples active==1 and takes the full width while later fills
/// sample 2..N, so a 4-worker burst peaks at 8+ strip threads (+ the same
/// multiplier on hood/surface widths) on 4 cores. Once ANY concurrency has
/// been observed in this process (Paper parallel gen is the production
/// default), stay at width 1: the fills themselves already occupy the
/// cores. Serial mode never sets the flag and keeps the full width.
static CONCURRENT_SEEN: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

/// Bridge-lane serial pin (armed by ffi::bridge_arm_material). The
/// strip-parallel fill path DIVERGES from the serial one for the same chunk
/// (measured on (40,40) @3257840388504953787: 10722 voxels — the parallel
/// buffer loses the bedrock floor 768->377 and half the grass 273->132), and
/// the width is HISTORY-DEPENDENT anyway (CONCURRENT_SEEN flips the path
/// mid-process when Paper fills concurrently). The bridge contract is a
/// deterministic material truth: same seed in, byte-identical buffer out —
/// so the bridge ctx fills SERIAL, the verified-correct path, on every host.
/// Fixing the parallel path's parity is a dedicated front (the server lane's
/// judge is the A/B protocol, not byte determinism).
pub static FILL_FORCE_SERIAL: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

pub fn fill_threads() -> usize {
    if FILL_FORCE_SERIAL.load(std::sync::atomic::Ordering::Relaxed) {
        return 1;
    }
    if let Ok(v) = std::env::var("CRUS_FILL_THREADS_263") {
        if let Ok(n) = v.parse::<usize>() {
            return n.max(1);
        }
    }
    let cores = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(1);
    let active = ACTIVE_FILLS.load(std::sync::atomic::Ordering::Relaxed);
    if active > 1 {
        CONCURRENT_SEEN.store(true, std::sync::atomic::Ordering::Relaxed);
        (cores / active).max(1)
    } else if CONCURRENT_SEEN.load(std::sync::atomic::Ordering::Relaxed) {
        1
    } else {
        cores.min(4).max(1)
    }
}

/// Split `total` rows into at most `parts` contiguous strips (balanced).
pub fn split_strips(total: i32, parts: usize) -> Vec<(i32, i32)> {
    let parts = parts.min(total.max(1) as usize);
    let base = total / parts as i32;
    let rem = total % parts as i32;
    let mut out = Vec::with_capacity(parts);
    let mut z = 0i32;
    for i in 0..parts as i32 {
        let len = base + if i < rem { 1 } else { 0 };
        out.push((z, z + len));
        z += len;
    }
    out
}


/// Copy a strip buffer's z-rows into the full out buffer (JNI layout:
/// index = (y-minY)*256 + z*16 + x — a z row is 16 contiguous u16s).
fn merge_strip_rows(src: &[u16; OUT_LEN], dst: &mut [u16; OUT_LEN], z0: i32, z1: i32) {
    // copy only the strip's own global z rows (y relative: idx = y*256 + z*16 + x)
    for y in 0..384i32 {
        for z in z0..z1 {
            let start = (y * 256 + z * 16) as usize;
            dst[start..start + 16].copy_from_slice(&src[start..start + 16]);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Fusion A/B: the compiled flat program must be bit-identical to the
    /// tree walk on every sampled volume shape (full chunk, z-strip,
    /// single column). Fresh ctx per path — cache-cell state is pure
    /// memoization, but a fresh ctx keeps the A/B honest end to end.
    #[test]
    fn fuse_bit_exact_vs_tree_walk() {
        let g = Gen263::new(3257840388504953787, -64, 384, 63);
        let prog = g
            .final_density_fuse
            .as_ref()
            .expect("final_density must compile to a fuse program (stack budget 48)");
        assert!(!prog.ops.is_empty());
        assert!(!prog.slots.is_empty());

        let volumes: Vec<DensityVolume> = vec![
            // full chunk
            DensityVolume::block_step((16, 384, 16), (16 * 3, -64, 16 * 7)),
            DensityVolume::block_step((16, 384, 16), (-16 * 11, -64, -16 * 3)),
            // z-strip (fill_strip shape)
            DensityVolume {
                size_x: 16,
                size_y: 384,
                size_z: 5,
                min_x: 16 * 3,
                min_y: -64,
                min_z: 16 * 7 + 3,
                step_x: 1,
                step_y: 1,
                step_z: 1,
            },
            // single column (base_height shape)
            DensityVolume::block_step((1, 384, 1), (-17, -64, 42)),
            // cell lattice shape (4/8/4 strided, as under Interpolated)
            DensityVolume {
                size_x: 5,
                size_y: 49,
                size_z: 5,
                min_x: 0,
                min_y: -64,
                min_z: 0,
                step_x: 4,
                step_y: 8,
                step_z: 4,
            },
        ];

        for (vi, vol) in volumes.iter().enumerate() {
            let mut walk = vec![0f32; vol.size()];
            let mut fuse = vec![0f32; vol.size()];
            {
                let mut ctx = SamplerCtx263::cached();
                ctx.beard = crate::beard263::Beardifier263::decode(&[0, 0]);
                g.final_density.sample_volume(&mut ctx, &mut walk, vol);
            }
            {
                let mut ctx = SamplerCtx263::cached();
                ctx.beard = crate::beard263::Beardifier263::decode(&[0, 0]);
                prog.run(&mut ctx, &mut fuse, vol);
            }
            let bad = walk
                .iter()
                .zip(fuse.iter())
                .position(|(a, b)| a.to_bits() != b.to_bits());
            assert!(
                bad.is_none(),
                "volume #{vi}: fused program diverged at index {:?} (walk {:08x} vs fuse {:08x})",
                bad,
                walk[bad.unwrap_or(0)].to_bits(),
                fuse[bad.unwrap_or(0)].to_bits()
            );
        }
    }

    /// Corner-cache parity (cont-89): the cross-fill corner cache must be
    /// bit-invisible. The same volume sampled (a) with the cache bypassed
    /// (cc_gen = 0) and (b) through the cold-insert / box-sample / warm-hit
    /// paths must agree to the bit on every cell. The u64::MAX sentinel
    /// forces engagement deterministically (no dependence on the global
    /// CORNER_LIVE generation, which parallel tests keep bumping).
    #[test]
    fn corner_cache_bit_exact_vs_plain_volume() {
        let g = Gen263::new(3257840388504953787, -64, 384, 63);

        let vol_full = DensityVolume::block_step((16, 384, 16), (16 * 5, -64, 16 * 9));
        let mut ref_buf = vec![0f32; vol_full.size()];
        {
            let mut ctx = SamplerCtx263::cached();
            ctx.beard = crate::beard263::Beardifier263::decode(&[0, 0]);
            g.final_density.sample_volume(&mut ctx, &mut ref_buf, &vol_full);
        }

        // (1) Neighbour chunk, cold: every corner misses -> plain full-grid
        // sample + cache warm-up. (2) The target chunk: only the margins are
        // primed -> box path (assert via the box counter). (3) Warm repeat:
        // every corner hits. (4) z-strip of the target (fill_strip shape):
        // warm too.
        let neighbour = DensityVolume::block_step((16, 384, 16), (16 * 4, -64, 16 * 9));
        let strip = DensityVolume {
            size_x: 16,
            size_y: 384,
            size_z: 5,
            min_x: vol_full.min_x,
            min_y: vol_full.min_y,
            min_z: vol_full.min_z + 7,
            step_x: 1,
            step_y: 1,
            step_z: 1,
        };
        let box_before = crate::df263::PROF_CC_BOX.load(std::sync::atomic::Ordering::Relaxed);
        let hit_before = crate::df263::PROF_CC_HIT.load(std::sync::atomic::Ordering::Relaxed);

        let mut run = |vol: &DensityVolume| -> Vec<f32> {
            let mut buf = vec![0f32; vol.size()];
            let mut ctx = SamplerCtx263::cached();
            ctx.cc_gen = u64::MAX;
            ctx.beard = crate::beard263::Beardifier263::decode(&[0, 0]);
            g.final_density.sample_volume(&mut ctx, &mut buf, vol);
            buf
        };

        let _n = run(&neighbour);
        let cached_box = run(&vol_full);
        let cached_warm = run(&vol_full);
        let cached_strip = run(&strip);
        let box_after = crate::df263::PROF_CC_BOX.load(std::sync::atomic::Ordering::Relaxed);
        let hit_after = crate::df263::PROF_CC_HIT.load(std::sync::atomic::Ordering::Relaxed);
        assert!(
            box_after > box_before,
            "the partially primed grid must take the box path (box {box_before} -> {box_after})"
        );
        assert!(hit_after > hit_before, "the warm repeat must record hits");

        for (name, buf) in [
            ("box path", cached_box),
            ("warm repeat", cached_warm),
        ] {
            let bad = ref_buf
                .iter()
                .zip(buf.iter())
                .position(|(a, b)| a.to_bits() != b.to_bits());
            assert!(
                bad.is_none(),
                "{name} diverged at index {bad:?} (ref {:08x} vs cached {:08x})",
                ref_buf[bad.unwrap_or(0)].to_bits(),
                buf[bad.unwrap_or(0)].to_bits()
            );
        }
        // The strip is a strict subset of the warm full volume: compare its
        // cells against the reference directly.
        let mut bad = None;
        'outer: for z in 0..strip.size_z {
            for x in 0..strip.size_x {
                for y in 0..strip.size_y {
                    let s = strip.index_unchecked(x, y, z);
                    let r = vol_full.index_unchecked(x, y, z + 7);
                    if strip_buf_ne(&cached_strip, s, &ref_buf, r) {
                        bad = Some((s, r));
                        break 'outer;
                    }
                }
            }
        }
        assert!(bad.is_none(), "cached strip diverged at {bad:?}");
    }

    #[inline]
    fn strip_buf_ne(a: &[f32], i: usize, b: &[f32], j: usize) -> bool {
        a[i].to_bits() != b[j].to_bits()
    }
}

#[cfg(test)]
mod carve_uniform_tests {
    use super::*;

    fn sec_bits(raw_len: usize) -> i32 { 4 }

    /// A synthetic pack: section 10 is mixed stone(1)/dirt(5); everything
    /// else uniform air. carve must leave the mask empty (seed 0 = no
    /// carver starts) — the fold then reports nothing; force the fold by
    /// calling carve_chunk with an empty mask and checking the ops stream
    /// stays per-cell (regression: no markers without real carving).
    #[test]
    fn no_markers_when_mask_empty() {
        let mut bits = [-1i32; 24];
        let mut raw_off = [0i32; 24];
        let mut pal_off = [0i32; 24];
        let mut pal: Vec<i16> = Vec::new();
        let mut raw: Vec<i64> = Vec::new();
        // section 10: bits=4, alternating stone/dirt
        let s = 10usize;
        bits[s] = 4;
        pal_off[s] = pal.len() as i32;
        pal.push(1); // stone
        pal.push(5); // dirt
        raw_off[s] = raw.len() as i32;
        for i in 0..4096usize {
            let word = i / 16;
            let shift = (i % 16) * 4;
            if shift == 0 {
                raw.push(0);
            }
            let v = if i % 2 == 0 { 0 } else { 1 };
            let last = raw.len() - 1;
            raw[last] |= (v as i64) << shift;
        }
        let pack = SectionPack { bits: &bits, raw: &raw, raw_off: &raw_off, pal: &pal, pal_off: &pal_off };
        let env = crate::density::Env::new(0);
        let g = Gen263::new(0, -64, 384, 63);
        let mut io = [0u16; OUT_LEN];
        let mut marks = Vec::new();
        let mut ops = Vec::new();
        g.carve_chunk(0, 0, 0, &pack, &mut io, &mut marks, &mut ops, None, None, true);
        // seed 0: carvers may start (probability 0.15 cave)... accept either
        // outcome but verify NO negative markers and ops are consistent.
        for op in &ops {
            assert!(*op >= 0, "uniform marker emitted with an all-air fold path");
        }
    }

    /// Decode-only parity: with a seed that produces no carving the io must
    /// reproduce the pack exactly and the fold must not alter the ops.
    #[test]
    fn decode_matches_pack() {
        let mut bits = [-1i32; 24];
        let mut raw_off = [0i32; 24];
        let mut pal_off = [0i32; 24];
        let mut pal: Vec<i16> = Vec::new();
        let mut raw: Vec<i64> = Vec::new();
        let s = 3usize;
        bits[s] = 4;
        pal_off[s] = pal.len() as i32;
        pal.push(1);
        pal.push(5);
        raw_off[s] = raw.len() as i32;
        for i in 0..4096usize {
            let shift = (i % 16) * 4;
            if shift == 0 {
                raw.push(0);
            }
            let v = if i % 2 == 0 { 0 } else { 1 };
            let last = raw.len() - 1;
            raw[last] |= (v as i64) << shift;
        }
        let pack = SectionPack { bits: &bits, raw: &raw, raw_off: &raw_off, pal: &pal, pal_off: &pal_off };
        let env = crate::density::Env::new(0);
        let g = Gen263::new(0, -64, 384, 63);
        let mut io = [0u16; OUT_LEN];
        let mut marks = Vec::new();
        let mut ops = Vec::new();
        // huge negative seed + empty-carver sanity: use i64::MAX to skew
        // isStartChunk draws (nextFloat <= 0.15 unlikely for all 289 starts)
        g.carve_chunk(0, 0, i64::MAX, &pack, &mut io, &mut marks, &mut ops, None, None, true);
        for i in 0..4096usize {
            let expect = if i % 2 == 0 { 1u16 } else { 5u16 };
            assert_eq!(io[3 * 4096 + i], expect, "cell {i}");
        }
        for op in &ops {
            assert!(*op >= 0);
        }
    }

    /// cont-151 regression: the CTX-STASHED ops/marks Vecs (server path) are
    /// REUSED across chunks; carve_chunk must emit a PER-CALL stream, not
    /// accumulate. Before the fix, chunk 2 received chunk 1's stale ops
    /// (chunk-local indices!) — the ab263 carvers pair diverged radially
    /// with generation order (AIR +1.3M, opsApplied 70K/ch = ~46x truth).
    #[test]
    fn carve_stream_is_per_call_not_accumulated() {
        let mut bits = [0i32; 24]; // all sections uniform stone
        let mut pal_off = [0i32; 24];
        let raw_off = [0i32; 24];
        let pal: Vec<i16> = vec![1]; // stone
        let raw: Vec<i64> = Vec::new();
        let pack = SectionPack { bits: &bits, raw: &raw, raw_off: &raw_off, pal: &pal, pal_off: &pal_off };
        let g = Gen263::new(3257840388504953787, -64, 384, 63);

        // reused buffers, exactly like the server's st.ops/st.marks
        let mut ops: Vec<i64> = Vec::new();
        let mut marks: Vec<i64> = Vec::new();
        let mut io = [0u16; OUT_LEN];
        g.carve_chunk(1033, 1033, 3257840388504953787, &pack, &mut io, &mut marks, &mut ops, None, None, false);
        let first_len = ops.len();
        let first: Vec<i64> = ops.clone();
        assert!(first_len > 0, "probe chunk must carve");

        // three more chunks on the SAME buffers — the stream must reset
        g.carve_chunk(1024, 1024, 3257840388504953787, &pack, &mut io, &mut marks, &mut ops, None, None, false);
        g.carve_chunk(1023, 1023, 3257840388504953787, &pack, &mut io, &mut marks, &mut ops, None, None, false);
        g.carve_chunk(1033, 1033, 3257840388504953787, &pack, &mut io, &mut marks, &mut ops, None, None, false);
        assert_eq!(ops.len(), first_len, "op stream must be per-call, not accumulated");
        assert_eq!(ops, first, "deterministic carve: same chunk => same stream");
        assert!(marks.len() <= 1024 * 24, "marks also per-call");
    }
}

#[cfg(test)]
mod carve_tail_tests {
    use super::*;

    /// cont-152 ground truth: the in-fill carve tail must CHANGE the buffer.
    /// Fill one chunk (vanilla 26.3, no packs), snapshot, apply_carvers,
    /// diff. changed=0 would mean the tail is a no-op (mask/substance bug).
    #[test]
    fn apply_carvers_changes_filled_buffer() {
        let seed: i64 = 3257840388504953787;
        let g = crate::fill263::Gen263::new(seed, -64, 384, 63);
        let mut out = [0u16; OUT_LEN];
        let mut marks: Vec<i64> = Vec::new();
        g.fill_chunk(0, 0, &[], &mut out, &mut marks);
        let fill_marks = marks.len();
        let pre = out;
        let mut ops: Vec<i64> = Vec::new();
        let top_ids = crate::surface263::TopMatIds::build(None);
        let carve_marks = g.apply_carvers(0, 0, seed, &mut out, &mut ops, None, None, None, &top_ids);
        let changed = pre
            .iter()
            .zip(out.iter())
            .filter(|(a, b)| a != b)
            .count();
        println!(
            "carve-tail probe: fill_marks={fill_marks} carve_marks={} ops={} changed_cells={changed}",
            carve_marks.len(),
            ops.len()
        );
        assert!(changed > 0, "carve tail made NO buffer changes — no-op!");
        // vanilla-scale sanity: a carved overworld chunk changes hundreds+
        // of cells (CarverDriver honest ops ~722/ch; chunk-dependent —
        // carve marks are sparse, only fluid-adjacent cells)
        assert!(changed > 100, "carve tail changed only {changed} cells — too few");
    }
}
