//! Features JNI (stage F1): deco engine exports + JVM upcall bridge for the
//! 3x3 WorldGenRegion queries (states/heights/biomes/canSurvive).
//!
//! Java protocol (com.planeta.crussty.ChunkGenNative):
//!   decoStates(ctx) -> String[]
//!   decoPlan(ctx) -> String[][]      (steps x names, FeatureSorter order)
//!   decoChunkPlan(ctx, String[] regionBiomes, int[] out) -> int runs
//!       out[2*k] = step, out[2*k+1] = index-in-step (step-major, index-ascending)
//!   decoRunFeature(ctx, long decoSeed, long paperSeed, int originX, originY,
//!       originZ, int step, int gid, DecoLevelBridge bridge, int[] out) -> int ops
//!       out[6*k ..+6] = x, y(abs), z, stateIdx, flags, aux
//!   decoDecoSeed(long levelSeed, int originX, int originZ) -> long
//!
//! DecoLevelBridge upcalls (resolved per decoRunFeature call):
//!   int height(int ty, int x, int z)          — vanilla getHeight semantics
//!   boolean stateIs(int x, int y, int z, String[] names)
//!   boolean fluidIs(int x, int y, int z, String[] names)
//!   boolean isReplaceable(int x, int y, int z)
//!   boolean isSolid(int x, int y, int z)
//!   boolean hasSturdyFace(int x, int y, int z, int dir)
//!   boolean wouldSurvive(String state, int x, int y, int z)
//!   boolean biomeHasFeature(int x, int y, int z, String placed)
//!   boolean outsideBuildHeight(int y)
//!   String stateFull(int x, int y, int z)      — full "block[props]" read
//!   boolean isSolidRender(int x, int y, int z) — PlaceOnGround decorator
//!
//! NOTE: the bridge methods must NOT call back into ChunkGenNative natives —
//! SESSIONS is held for the duration of decoRunFeature (std Mutex is not
//! reentrant; see surface_assign_ids deadlock history).

use crate::features_deco::{DecoLevel, DecoLevelExt, HeightmapTy};
use crate::features_master::{chunk_plan, decoration_seed, run_feature_master};
use crate::features_placement::BlockPos;
use jni_sys::{jint, jintArray, jlong, jobject, jobjectArray, jstring};

// ---------------------------------------------------------------------------
// run-phase split profiler (CRUS_RUN_PROF=1): where does the decoRunFeature
// wall go — native compute vs the snapshot loader JNI (sections) vs the other
// bridge upcalls. Accumulated across calls; printed + reset at decoChunkBegin
// every PROF_EVERY chunks.
// ---------------------------------------------------------------------------
static PROF_LOADER_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_LOADER_N: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_PARSE_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_NATIVE_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_RUNS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_STATE_FULL_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_STATE_FULL_N: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_SOLIDR_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_SOLIDR_N: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static PROF_CHUNKS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
const PROF_EVERY: u64 = 16;

// cont-175 batch-call economics (native side): where does decoRunBatch's wall
// go INSIDE the call — lock wait, pre-run setup (run_pairs read + JniLevel::new
// + ChunkLevel::new + array pins), the run_batch_core compute, and the total
// wall. Printed every 200 calls; complements the Java-side [batch-kind] probe.
static B_N: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_LOCK_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_SETUP_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_RUN_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_WALL_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
// cont-190 E3 probe: per-phase sub-clocks of the batch span (the 16x
// reconciliation hunt — batch-t runs=4.15ms/call vs PROF_NATIVE 0.33ms/call
// on the SAME Instant timebase). FLUSH_NS = SetIntArrayRegion write-backs,
// CORECLOCK_NS = the per-call core span re-measured around catch_unwind,
// SUMDT_NS = the sum of per-run dts reported by run_batch_core (an
// independent view of the core from INSIDE the loop), ANOM = back-to-back
// prof_now() deltas > 1ms (clock-jump detector).
static B_FLUSH_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_CORECLOCK_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_SUMDT_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_ANOM_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
// cont-207 BDIAG: the per-call thread-CPU span (vs the wall) + the sum of
// per-run thread-CPU deltas from run_batch_core. cpu ≪ wall ⇒ the call BLOCKS
// (lock/futex/desched); runcpu ≈ cpu with sumdt ≫ runcpu ⇒ the RUNS block.
static B_CPU_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_RUNCPU_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
static B_EPOCH: std::sync::OnceLock<std::time::Instant> = std::sync::OnceLock::new();
#[inline]
fn b_now() -> u64 {
    B_EPOCH.get_or_init(std::time::Instant::now).elapsed().as_nanos() as u64
}
fn b_tick(lock: u64, setup: u64, run: u64, wall: u64, flush: u64, coreclock: u64, sumdt: u64, anom: u64, cpu: u64, runcpu: u64) {
    B_LOCK_NS.fetch_add(lock, std::sync::atomic::Ordering::Relaxed);
    B_SETUP_NS.fetch_add(setup, std::sync::atomic::Ordering::Relaxed);
    B_RUN_NS.fetch_add(run, std::sync::atomic::Ordering::Relaxed);
    B_WALL_NS.fetch_add(wall, std::sync::atomic::Ordering::Relaxed);
    B_FLUSH_NS.fetch_add(flush, std::sync::atomic::Ordering::Relaxed);
    B_CORECLOCK_NS.fetch_add(coreclock, std::sync::atomic::Ordering::Relaxed);
    B_SUMDT_NS.fetch_add(sumdt, std::sync::atomic::Ordering::Relaxed);
    B_ANOM_NS.fetch_add(anom, std::sync::atomic::Ordering::Relaxed);
    B_CPU_NS.fetch_add(cpu, std::sync::atomic::Ordering::Relaxed);
    B_RUNCPU_NS.fetch_add(runcpu, std::sync::atomic::Ordering::Relaxed);
    let n = B_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed) + 1;
    if n % 200 == 0 {
        let g = |c: &std::sync::atomic::AtomicU64| {
            c.load(std::sync::atomic::Ordering::Relaxed) as f64
        };
        let w = g(&B_WALL_NS);
        eprintln!(
            "[crussty] [batch-t] n={} wall={:.1}ms (per call: wall={:.2}ms lock={:.3} setup={:.3} runs={:.2} flush={:.3} coreclock={:.3} sumdt={:.3} anom={:.3} cpu={:.3} runcpu={:.3})",
            n, w / 1e6, w / 1e6 / n as f64, g(&B_LOCK_NS) / 1e6 / n as f64,
            g(&B_SETUP_NS) / 1e6 / n as f64, g(&B_RUN_NS) / 1e6 / n as f64,
            g(&B_FLUSH_NS) / 1e6 / n as f64, g(&B_CORECLOCK_NS) / 1e6 / n as f64,
            g(&B_SUMDT_NS) / 1e6 / n as f64, g(&B_ANOM_NS) / 1e6 / n as f64,
            g(&B_CPU_NS) / 1e6 / n as f64, g(&B_RUNCPU_NS) / 1e6 / n as f64,
        );
    }
}

static PROF_EPOCH: std::sync::OnceLock<std::time::Instant> = std::sync::OnceLock::new();

#[inline]
fn prof_now() -> u64 {
    PROF_EPOCH.get_or_init(std::time::Instant::now).elapsed().as_nanos() as u64
}

fn prof_chunk_tick() {
    let n = PROF_CHUNKS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    if n % PROF_EVERY != PROF_EVERY - 1 {
        return;
    }
    // cont-190: RP=0 pays zero diagnostics — no tick print, no PROF_FEAT lock
    // cont-207: OT=1 (ore diag) also prints — the ore counters are collected
    // under the diag gate regardless; RP keeps its PROF_FEAT mutex tax off.
    if !prof_on() && !crate::features_place::ore_prof::diag_on() {
        return;
    }
    let l = PROF_LOADER_NS.swap(0, std::sync::atomic::Ordering::Relaxed);
    let ln = PROF_LOADER_N.swap(0, std::sync::atomic::Ordering::Relaxed);
    let p = PROF_PARSE_NS.swap(0, std::sync::atomic::Ordering::Relaxed);
    let nat = PROF_NATIVE_NS.swap(0, std::sync::atomic::Ordering::Relaxed);
    let runs = PROF_RUNS.swap(0, std::sync::atomic::Ordering::Relaxed);
    let sf = PROF_STATE_FULL_NS.swap(0, std::sync::atomic::Ordering::Relaxed);
    let sfn = PROF_STATE_FULL_N.swap(0, std::sync::atomic::Ordering::Relaxed);
    let sr = PROF_SOLIDR_NS.swap(0, std::sync::atomic::Ordering::Relaxed);
    let srn = PROF_SOLIDR_N.swap(0, std::sync::atomic::Ordering::Relaxed);
    crate::ffi::log_warn(&format!(
        "[run-prof] chunks=16 runs={} native={:.3}ms loader={:.3}ms/{}sec (jni={:.3} parse={:.3}) state_full={:.3}ms/{} solid_render={:.3}ms/{}",
        runs,
        nat as f64 / 16.0 / 1e6,
        l as f64 / 16.0 / 1e6,
        ln / 16,
        l.saturating_sub(p) as f64 / 16.0 / 1e6,
        p as f64 / 16.0 / 1e6,
        sf as f64 / 16.0 / 1e6,
        sfn / 16,
        sr as f64 / 16.0 / 1e6,
        srn / 16,
    ));
    // ore internals: where the place_ore work goes (exact call counts,
    // cont-118 — the old 1/8 Instant::now sampler distorted x~6 and was
    // JIT/CPU-dependent; wall attribution stays with [run-prof] native=)
    let ore = crate::features_place::ore_prof::drain();
    crate::ffi::log_warn(&format!(
        "[ore-prof] tag={} nodes={} hm={} air={} cverd={} cells={} (calls/window, exact)",
        ore[0], ore[1], ore[2], ore[3], ore[4], ore[5],
    ));
    // cont-184 (parallel session) compat: the OT= harness legs print this
    // line; it is fed by the same TIMES slots as [ore-prof t] below.
    let ore_w = crate::features_place::ore_prof::drain_wall();
    if ore_w.iter().any(|&t| t > 0) {
        crate::ffi::log_warn(&format!(
            "[ore-prof-wall] tag={:.2}ms nodes={:.2}ms hm={:.2}ms air={:.2}ms (window, OT=1/diag)",
            ore_w[0] as f64 / 1e6, ore_w[1] as f64 / 1e6, ore_w[2] as f64 / 1e6, ore_w[3] as f64 / 1e6,
        ));
    }
    let ot = crate::features_place::ore_prof::drain_times();
    if ot.iter().any(|&t| t > 0) {
        let cs = crate::features_place::ore_prof::drain_cand_split();
        crate::ffi::log_warn(&format!(
            "[ore-prof cand] pre={:.2}ms post={:.2}ms (candidate-path bisect, window segment)",
            cs[0] as f64 / 1e6,
            cs[1] as f64 / 1e6,
        ));
        crate::ffi::log_warn(&format!(
            "[ore-prof t] tag={:.2}ms nodes={:.2}ms hm={:.2}ms air={:.2}ms cverd={:.2}ms (stage wall/window, diag)",
            ot[0] as f64 / 1e6,
            ot[1] as f64 / 1e6,
            ot[2] as f64 / 1e6,
            ot[3] as f64 / 1e6,
            ot[4] as f64 / 1e6,
        ));
        // cont-191: the full slot map — gate-query/vein-body/bplan/grid-build/
        // wgc/cverdb/biof wall — the per-run cut front needs the shared
        // engine's stage shares, not only the ore internals.
        crate::ffi::log_warn(&format!(
            "[ore-prof t2] gateq={:.2} orebody={:.2} bplan={:.2} gridb={:.2} s9={:.2} wgc={:.2} cverdb={:.2} bioft={:.2} boxw={:.2} itern={}ms (stage wall/window, diag)",
            ot[5] as f64 / 1e6,
            ot[6] as f64 / 1e6,
            ot[7] as f64 / 1e6,
            ot[8] as f64 / 1e6,
            ot[9] as f64 / 1e6,
            ot[10] as f64 / 1e6,
            ot[11] as f64 / 1e6,
            ot[13] as f64 / 1e6,
            ot[14] as f64 / 1e6,
            ot[15],
        ));
    }
    // top-10 features by accumulated native wall (window only)
    let mut top: Vec<(String, u64, u64)> = PROF_FEAT
        .lock()
        .unwrap()
        .iter()
        .map(|(k, v)| (k.clone(), v.0, v.1))
        .collect();
    top.sort_by(|a, b| b.1.cmp(&a.1));
    let mut s = String::from("[run-prof-top]");
    for (i, (name, ns, cnt)) in top.iter().take(10).enumerate() {
        if i > 0 {
            s.push(',');
        }
        s.push_str(&format!(" {}={:.1}us/{}", trim_name(name), *ns as f64 / 16.0 / 1e3, cnt / 16));
    }
    crate::ffi::log_warn(&s);
    PROF_FEAT.lock().unwrap().clear();
}

fn trim_name(n: &str) -> String {
    let short = n.rsplit(':').next().unwrap_or(n);
    short.chars().take(24).collect()
}

/// feature name -> (ns, calls) for the current prof window
static PROF_FEAT: std::sync::LazyLock<std::sync::Mutex<std::collections::HashMap<String, (u64, u64)>>> =
    std::sync::LazyLock::new(|| std::sync::Mutex::new(std::collections::HashMap::new()));

/// cont-190: the per-feature attribution block takes the GLOBAL PROF_FEAT
/// mutex on EVERY decoRunBatch call, UNGATED. With 2 deco lanes racing on 2
/// oversubscribed cores the waiter sleeps while the holder is preempted
/// mid-critical-section: [batch-t] measured 4.26ms/call of "runs" wall vs
/// PROF_NATIVE_NS 0.33ms/call of real compute — ~3.9ms/call = futex wait on
/// this mutex alone, ~9 ms/ch of the deco run wall = the profiler taxing the
/// production path it is supposed to observe (run-prof native= vs batch-t
/// runs= vs Java batch-kind reconciliation, leg190_diag1). Gate EVERYTHING
/// behind CRUS_RUN_PROF: off = the hot path is lock-free; on = diagnostics
/// exactly as before.
static PROF_ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();

/// cont-190: per-thread ops/per_run staging buffers for the batch lane's
/// SetIntArrayRegion flush (the critical-pin replacement — see the decoRunBatch
/// comment). Resized up on demand; the pointers are stable across a call.
std::thread_local! {
    static BATCH_OUT_BUF: std::cell::RefCell<Vec<i32>> = std::cell::RefCell::new(Vec::new());
    static BATCH_PER_BUF: std::cell::RefCell<Vec<i32>> = std::cell::RefCell::new(Vec::new());
}

#[inline]
fn prof_on() -> bool {
    *PROF_ON.get_or_init(|| std::env::var("CRUS_RUN_PROF").as_deref() == Ok("1"))
}

/// CRUS_SNAP_RANGE=1 — the sy-1..sy+1 batch loader A/B (default OFF, see the
/// loader comment for the measured numbers).
static SNAP_RANGE_ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();

// ---------------------------------------------------------------------------
// JVM upcall bridge (DecoLevel impl over the real WorldGenRegion)
// ---------------------------------------------------------------------------

// cont-135 (Q1, deco-wrapper audit): JniLevel::new resolved 19 method IDs +
// ~19 CString allocs + one std::env::var on EVERY decoRunFeature (~73/chunk)
// and oreRunConfigured (~250/chunk on the ore leg). The bridge class is
// process-stable (one plugin, one classloader, never unloaded), so the table
// is built ONCE into a global ref and reused. jmethodID/jclass are JVM
// process globals — safe to share across gen threads (holder is Send+Sync;
// JNI functions themselves take the caller's env per call).
struct BridgeCache {
    class: jni_sys::jclass, // global ref (kept alive for the mids)
    mids: BridgeMids,
}
unsafe impl Send for BridgeCache {}
unsafe impl Sync for BridgeCache {}
static BRIDGE_CACHE: std::sync::OnceLock<Option<BridgeCache>> = std::sync::OnceLock::new();
static NOUPCALL_ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();

#[derive(Clone, Copy)]
struct BridgeMids {
    is_air: jni_sys::jmethodID,
    tag_is: jni_sys::jmethodID,
    state_name: jni_sys::jmethodID,
    name_is_solid: jni_sys::jmethodID,
    height: jni_sys::jmethodID,
    state_is: jni_sys::jmethodID,
    fluid_is: jni_sys::jmethodID,
    is_replaceable: jni_sys::jmethodID,
    is_solid: jni_sys::jmethodID,
    has_sturdy_face: jni_sys::jmethodID,
    would_survive: jni_sys::jmethodID,
    biome_has_feature: jni_sys::jmethodID,
    outside_build_height: jni_sys::jmethodID,
    state_full: jni_sys::jmethodID,
    is_solid_render: jni_sys::jmethodID,
    deco_snap_section: jni_sys::jmethodID,
    deco_snap_section_range: jni_sys::jmethodID,
    deco_snap_biome0: jni_sys::jmethodID,
    deco_heightmaps: jni_sys::jmethodID,
    /// SOFT resolve (not in the ok[] gate): an older plugin jar without
    /// tagMembers only degrades to the per-cell tagIs bridge (None), the
    /// hard-resolved mids above still gate JniLevel::new.
    tag_members: jni_sys::jmethodID,
    /// SOFT resolve (not in the ok[] gate): freeze_top_layer verdict upcall
    /// (native FreezeTopLayerFeature). An older jar without freezeChecks
    /// degrades the feature to bailing-with-zero-ops at place time (no RNG
    /// consumed — safe), every other feature keeps running.
    freeze_checks: jni_sys::jmethodID,
    /// cont-157 SOFT resolve: batched 16x16 freeze verdicts (one JNI crossing
    /// per freeze run instead of 256). Older jars without freezeChecksBatch
    /// fall back to the per-column freeze_checks loop (bit-identical).
    freeze_checks_batch: jni_sys::jmethodID,
    /// cont-172 SOFT resolve: batched biome climates for the NATIVE freeze
    /// verdicts (one crossing per unique-name batch, cached process-wide in
    /// the .so). Older jars without freezeClimates keep the bridge lane.
    freeze_climates: jni_sys::jmethodID,
    /// cont-172 freeze v2 SOFT resolve: the LIVE MOTION_BLOCKING heightmap
    /// (256 getFirstAvailable values, one crossing per freeze run) — the
    /// exact truth the bridge batch reads, delivered in bulk.
    freeze_heights: jni_sys::jmethodID,
}

pub struct JniLevel<'a> {
    env: *mut jni_sys::JNIEnv,
    obj: jobject,
    mids: BridgeMids,
    /// uid -> placed name (BiomeFilter upcalls carry names)
    uid_names: &'a [String],
    min_y: i32,
    max_y: i32,
    trace: std::cell::Cell<u32>,
    /// CRUS_DECO_NOUPCALL=1: dummy every upcall (height->min_y, bools->false)
    /// — measures the native-only floor of decoRunFeature. Output garbage,
    /// timings honest.
    no_upcall: bool,
}

impl<'a> JniLevel<'a> {
    fn trace_tick(&self) -> bool {
        let t = self.trace.get();
        self.trace.set(t + 1);
        t < 5
    }
    #[inline]
    fn noup(&self) -> bool {
        self.no_upcall
    }

    /// cont-157: ONE JNI crossing for the 16x16 freeze pass. Java loops the
    /// SAME freezeChecks per column (same writes, same DecoStats counters,
    /// same order) and returns the 256 packed verdicts. None = old jar /
    /// upcalls disabled / exception — the trait fallback runs per-column.
    fn freeze_checks_batch_impl(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        if self.noup() || self.mids.freeze_checks_batch.is_null() {
            if !self.noup() {
                static DBG_ON: std::sync::atomic::AtomicBool =
                    std::sync::atomic::AtomicBool::new(false);
                if !DBG_ON.swap(true, std::sync::atomic::Ordering::Relaxed) {
                    eprintln!("[freeze-diag] batch mid NULL — per-column fallback");
                }
            }
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [Self::val_i(ox), Self::val_i(oz)];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.freeze_checks_batch,
                ivals.as_ptr(),
            );
            if r.is_null() || ((*tbl).v1_2.ExceptionCheck)(self.env) {
                if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                    static DESC_ON: std::sync::atomic::AtomicBool =
                        std::sync::atomic::AtomicBool::new(false);
                    if !DESC_ON.swap(true, std::sync::atomic::Ordering::Relaxed) {
                        ((*tbl).v1_1.ExceptionDescribe)(self.env);
                        eprintln!("[freeze-diag] batch call threw (once)");
                    }
                }
                if !r.is_null() {
                    ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                }
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return None;
            }
            let p = ((*tbl).v1_1.GetIntArrayElements)(self.env, r as jni_sys::jintArray, std::ptr::null_mut());
            if p.is_null() {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let mut out = [0i32; 256];
            std::ptr::copy_nonoverlapping(p, out.as_mut_ptr(), 256);
            ((*tbl).v1_1.ReleaseIntArrayElements)(
                self.env,
                r as jni_sys::jintArray,
                p,
                jni_sys::JNI_ABORT,
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            Some(out)
        }
    }
}

impl<'a> JniLevel<'a> {
    pub unsafe fn new(
        env: *mut jni_sys::JNIEnv,
        obj: jobject,
        uid_names: &'a [String],
        min_y: i32,
        max_y: i32,
    ) -> Option<Self> {
        let tbl = *env;
        let no_upcall = *NOUPCALL_ON.get_or_init(|| {
            std::env::var("CRUS_DECO_NOUPCALL").ok().as_deref() == Some("1")
        });
        // Fast path: table built on an earlier call — no JNI resolves, one
        // IsSameObject identity guard (plugin reload swaps classloaders:
        // same method names, DIFFERENT Class objects — stale jmethodIDs
        // would be UB; on mismatch the table is rebuilt and the stale
        // global ref dropped so the old classloader can be collected).
        let bc = 'build: {
            if let Some(Some(bc)) = BRIDGE_CACHE.get() {
                let cur = ((*tbl).v1_1.GetObjectClass)(env, obj);
                let same = !cur.is_null()
                    && ((*tbl).v1_1.IsSameObject)(
                        env,
                        cur as jni_sys::jobject,
                        bc.class as jni_sys::jobject,
                    ) == jni_sys::JNI_TRUE;
                if !cur.is_null() {
                    ((*tbl).v1_1.DeleteLocalRef)(env, cur as jni_sys::jobject);
                }
                if same {
                    break 'build bc;
                }
                ((*tbl).v1_1.DeleteGlobalRef)(env, bc.class as jni_sys::jobject);
            }
            let built: Option<BridgeCache> = unsafe {
                    let class = ((*tbl).v1_1.GetObjectClass)(env, obj);
                    if class.is_null() {
                        None
                    } else {
                        let gref = ((*tbl).v1_1.NewGlobalRef)(env, class);
                        ((*tbl).v1_1.DeleteLocalRef)(env, class);
                        let mid = |name: &str, sig: &str| -> jni_sys::jmethodID {
                            let n = std::ffi::CString::new(name).unwrap();
                            let s = std::ffi::CString::new(sig).unwrap();
                            ((*tbl).v1_1.GetMethodID)(env, gref, n.as_ptr(), s.as_ptr())
                        };
                        let mids = BridgeMids {
                            is_air: mid("isAir", "(III)Z"),
                            tag_is: mid("tagIs", "(IIILjava/lang/String;)Z"),
                            state_name: mid("stateName", "(III)Ljava/lang/String;"),
                            name_is_solid: mid("nameIsSolid", "(Ljava/lang/String;)Z"),
                            height: mid("height", "(III)I"),
                            state_is: mid("stateIs", "(III[Ljava/lang/String;)Z"),
                            fluid_is: mid("fluidIs", "(III[Ljava/lang/String;)Z"),
                            is_replaceable: mid("isReplaceable", "(III)Z"),
                            is_solid: mid("isSolid", "(III)Z"),
                            has_sturdy_face: mid("hasSturdyFace", "(IIII)Z"),
                            would_survive: mid("wouldSurvive", "(Ljava/lang/String;III)Z"),
                            biome_has_feature: mid("biomeHasFeature", "(IIILjava/lang/String;)Z"),
                            outside_build_height: mid("outsideBuildHeight", "(I)Z"),
                            state_full: mid("stateFull", "(III)Ljava/lang/String;"),
                            is_solid_render: mid("isSolidRender", "(III)Z"),
                            deco_snap_section: mid("decoSnapSection", "(III)[B"),
                            deco_snap_section_range: mid("decoSnapSectionRange", "(IIII)[B"),
                            deco_snap_biome0: mid("decoSnapBiome0", "(III)[B"),
                            deco_heightmaps: mid("decoHeightmaps", "(II)[I"),
                            tag_members: mid("tagMembers", "(Ljava/lang/String;)[Ljava/lang/String;"),
                            freeze_checks: mid("freezeChecks", "(II)I"),
                            freeze_checks_batch: mid("freezeChecksBatch", "(II)[I"),
                            freeze_climates: mid(
                                "freezeClimates",
                                "([Ljava/lang/String;)[F",
                            ),
                            freeze_heights: mid("freezeHeights", "(II)[I"),
                        };
                        let ok = [
                            mids.is_air,
                            mids.tag_is,
                            mids.state_name,
                            mids.name_is_solid,
                            mids.height,
                            mids.state_is,
                            mids.fluid_is,
                            mids.is_replaceable,
                            mids.is_solid,
                            mids.has_sturdy_face,
                            mids.would_survive,
                            mids.biome_has_feature,
                            mids.outside_build_height,
                            mids.state_full,
                            mids.is_solid_render,
                            mids.deco_snap_section,
                            mids.deco_snap_section_range,
                            mids.deco_heightmaps,
                        ]
                        .iter()
                        .all(|m| !m.is_null());
                        if ok && !gref.is_null() {
                            Some(BridgeCache { class: gref, mids })
                        } else {
                            None
                        }
                    }
                };
                // A None (old jar / broken env) is cached too — the same
                // class resolves the same way on every call, so a per-call
                // retry cannot produce a different answer. (Exception: a
                // plugin RELOAD yields a different Class — caught by the
                // IsSameObject guard above, which forces a rebuild.)
                let _ = BRIDGE_CACHE.set(built);
                match BRIDGE_CACHE.get() {
                    Some(Some(bc)) => bc,
                    _ => return None,
                }
        };
        let mids = bc.mids;
        Some(JniLevel {
            env,
            obj,
            mids,
            uid_names,
            min_y,
            max_y,
            trace: std::cell::Cell::new(0),
            no_upcall,
        })
    }

    #[inline]
    fn z_call(&self, mid: jni_sys::jmethodID, args: &[jni_sys::jvalue]) -> bool {
        if self.noup() {
            return false;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            // A-variant takes a jvalue* — the plain Call*Method is C-varargs
            // and a Rust slice would be read as a single jvalue (JVM crash).
            let r = ((*tbl).v1_1.CallBooleanMethodA)(self.env, self.obj, mid, args.as_ptr());
            if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return false;
            }
            r
        }
    }

    /// One section snapshot from the bridge (DecoDriver.decoSnapSection).
    /// cont-135 (Q3, deco-wrapper audit): Java now returns its REUSABLE
    /// serialize buffer (GetArrayLength = capacity >= payload; parse_section
    /// is strictly sequential and tolerates the trailing bytes), so both the
    /// Java-side Arrays.copyOf and the native-side to_vec() copy are gone.
    fn snap_section(&self, cx: i32, cz: i32, sec_y: i32) -> Option<crate::features_snap::SnapSection> {
        if self.noup() {
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [
                Self::val_i(cx),
                Self::val_i(cz),
                Self::val_i(sec_y),
            ];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.deco_snap_section,
                ivals.as_ptr(),
            ) as jni_sys::jbyteArray;
            if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return None;
            }
            if r.is_null() {
                return None;
            }
            let len = ((*tbl).v1_1.GetArrayLength)(self.env, r as jni_sys::jarray) as usize;
            if len == 0 {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let p = ((*tbl).v1_1.GetByteArrayElements)(self.env, r, std::ptr::null_mut());
            if p.is_null() {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let parsed = crate::features_snap::parse_section(std::slice::from_raw_parts(
                p as *const u8,
                len,
            ));
            ((*tbl).v1_2.ReleaseByteArrayElements)(
                self.env,
                r,
                p,
                jni_sys::JNI_ABORT,
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            parsed
        }
    }

    /// Batch variant: n consecutive sections of one chunk column, one JNI
    /// crossing (DecoDriver.decoSnapSectionRange; length-prefixed payloads).
    fn snap_section_range(&self, cx: i32, cz: i32, sec_y: i32, n: i32) -> Option<Vec<u8>> {
        if self.noup() {
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [
                Self::val_i(cx),
                Self::val_i(cz),
                Self::val_i(sec_y),
                Self::val_i(n),
            ];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.deco_snap_section_range,
                ivals.as_ptr(),
            ) as jni_sys::jbyteArray;
            if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return None;
            }
            if r.is_null() {
                return None;
            }
            let len = ((*tbl).v1_1.GetArrayLength)(self.env, r as jni_sys::jarray) as usize;
            if len == 0 {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let p = ((*tbl).v1_1.GetByteArrayElements)(self.env, r, std::ptr::null_mut());
            if p.is_null() {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let out = std::slice::from_raw_parts(p as *const u8, len).to_vec();
            ((*tbl).v1_2.ReleaseByteArrayElements)(
                self.env,
                r,
                p,
                jni_sys::JNI_ABORT,
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            Some(out)
        }
    }

    /// cont-221: biome-ONLY section payload (decoSnapBiome0, (IIII)[B) —
    /// the quart fallback lane's cheap fetch (~200B vs the ~1-2KB full
    /// section; see features_snap::BioSnap for the wire format).
    fn bio_section(&self, cx: i32, cz: i32, sec_y: i32) -> Option<Vec<u8>> {
        if self.noup() {
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [Self::val_i(cx), Self::val_i(cz), Self::val_i(sec_y)];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.deco_snap_biome0,
                ivals.as_ptr(),
            ) as jni_sys::jbyteArray;
            if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return None;
            }
            let len = ((*tbl).v1_1.GetArrayLength)(self.env, r as jni_sys::jarray) as usize;
            if len == 0 {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let p = ((*tbl).v1_1.GetByteArrayElements)(self.env, r, std::ptr::null_mut());
            if p.is_null() {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let out = std::slice::from_raw_parts(p as *const u8, len).to_vec();
            ((*tbl).v1_2.ReleaseByteArrayElements)(
                self.env,
                r,
                p,
                jni_sys::JNI_ABORT,
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            Some(out)
        }
    }

    /// WG heightmap handshake: 512 i32 (WS_WG 256 + OF_WG 256, +1
    /// semantics) per region chunk — replaces the per-column height upcalls.
    fn heightmaps(&self, cx: i32, cz: i32) -> Option<Vec<i32>> {
        if self.noup() {
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [Self::val_i(cx), Self::val_i(cz)];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.deco_heightmaps,
                ivals.as_ptr(),
            ) as jni_sys::jintArray;
            if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return None;
            }
            if r.is_null() {
                return None;
            }
            let len = ((*tbl).v1_1.GetArrayLength)(self.env, r as jni_sys::jarray) as usize;
            if len < 512 {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let p = ((*tbl).v1_1.GetIntArrayElements)(self.env, r, std::ptr::null_mut());
            if p.is_null() {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let out = std::slice::from_raw_parts(p, 512).to_vec();
            ((*tbl).v1_2.ReleaseIntArrayElements)(
                self.env,
                r,
                p,
                jni_sys::JNI_ABORT,
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            Some(out)
        }
    }

    fn new_jstring(&self, s: &str) -> Option<jni_sys::jstring> {
        let tbl = unsafe { *self.env };
        let c = std::ffi::CString::new(s).ok()?;
        unsafe {
            let js = ((*tbl).v1_1.NewStringUTF)(self.env, c.as_ptr());
            if js.is_null() || ((*tbl).v1_2.ExceptionCheck)(self.env) {
                return None;
            }
            Some(js)
        }
    }

    fn new_string_array(&self, items: &[String]) -> Option<jobjectArray> {
        let tbl = unsafe { *self.env };
        unsafe {
            let class = ((*tbl).v1_1.FindClass)(self.env, c"java/lang/String".as_ptr());
            if class.is_null() {
                return None;
            }
            let arr = ((*tbl).v1_1.NewObjectArray)(self.env, items.len() as jni_sys::jsize, class, std::ptr::null_mut());
            if arr.is_null() {
                return None;
            }
            for (i, s) in items.iter().enumerate() {
                let Some(js) = self.new_jstring(s) else { return None };
                ((*tbl).v1_1.SetObjectArrayElement)(self.env, arr, i as jni_sys::jsize, js);
            }
            Some(arr)
        }
    }

    #[inline]
    fn val_i(v: i32) -> jni_sys::jvalue {
        jni_sys::jvalue { i: v }
    }

    #[inline]
    fn val_l(v: jobject) -> jni_sys::jvalue {
        jni_sys::jvalue { l: v }
    }
}

impl<'a> DecoLevel for JniLevel<'a> {
    fn min_y(&self) -> i32 {
        self.min_y
    }
    fn max_y(&self) -> i32 {
        self.max_y
    }
    fn height(&self, ty: HeightmapTy, x: i32, z: i32) -> i32 {
        if self.noup() {
            return self.min_y;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [
                Self::val_i(ty as i32),
                Self::val_i(x),
                Self::val_i(z),
            ];
            let tr = self.trace_tick();
            let r = ((*tbl).v1_1.CallIntMethodA)(
                self.env,
                self.obj,
                self.mids.height,
                ivals.as_ptr(),
            );
            let exc = ((*tbl).v1_2.ExceptionCheck)(self.env);
            if tr {
                crate::ffi::log_warn(&format!(
                    "[jni-dbg] height ty={} x={x} z={z} -> {r} exc={exc}", ty as i32
                ));
            }
            if exc {
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return self.min_y(); // heights below min disable heightmap moves
            }
            r
        }
    }
    fn state(&self, pos: BlockPos) -> u32 {
        // opaque id: encode the coords so downstream string comparisons go to
        // the bridge anyway; predicates always call state_is/state through
        // JniLevelExt paths that carry the real query.
        let _ = pos;
        0
    }
    fn fluid(&self, pos: BlockPos) -> u32 {
        let _ = pos;
        0
    }
    fn biome_has_feature(&self, pos: BlockPos, feature: u32) -> bool {
        let Some(name) = self.uid_names.get(feature as usize) else { return false };
        let Some(js) = self.new_jstring(name) else { return false };
        self.z_call(
            self.mids.biome_has_feature,
            &[
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
                Self::val_l(js),
            ],
        )
    }
    fn can_survive(&self, state: &str, pos: BlockPos) -> bool {
        let Some(js) = self.new_jstring(state) else { return false };
        self.z_call(
            self.mids.would_survive,
            &[
                Self::val_l(js),
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
            ],
        )
    }
    fn is_air(&self, pos: BlockPos) -> bool {
        self.z_call(
            self.mids.is_air,
            &[Self::val_i(pos.x), Self::val_i(pos.y), Self::val_i(pos.z)],
        )
    }
    fn is_replaceable(&self, pos: BlockPos) -> bool {
        self.z_call(
            self.mids.is_replaceable,
            &[Self::val_i(pos.x), Self::val_i(pos.y), Self::val_i(pos.z)],
        )
    }
    fn is_solid(&self, pos: BlockPos) -> bool {
        self.z_call(
            self.mids.is_solid,
            &[Self::val_i(pos.x), Self::val_i(pos.y), Self::val_i(pos.z)],
        )
    }
    fn has_sturdy_face(&self, pos: BlockPos, dir: u8) -> bool {
        self.z_call(
            self.mids.has_sturdy_face,
            &[
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
                Self::val_i(dir as i32),
            ],
        )
    }
    fn is_outside_build_height(&self, y: i32) -> bool {
        // The Java bridge computes `y < reg.getMinY() || y >= reg.getMaxY()`
        // (DecoDriver.outsideBuildHeight) — pure arithmetic over constants
        // that are ALREADY the min_y/max_y JNI args of this run (runChunk
        // passes oy=reg.getMinY(), maxY=reg.getMaxY()). Every env_scan step
        // calls this (pillar scans: up to 32+32 steps x ~1300 placements per
        // pillar placed-feature) — the JNI crossing was pure waste.
        y < self.min_y || y >= self.max_y
    }
}

impl<'a> DecoLevelExt for JniLevel<'a> {
    /// full state string for tree reads (props included). NOTE: the
    /// OverlayLevel wrapper serves its own writes first — this is the
    /// WORLD-side read only.
    fn state_full(&self, pos: BlockPos) -> String {
        let t0 = prof_now();
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
            ];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.state_full,
                ivals.as_ptr(),
            );
            if r.is_null() {
                PROF_STATE_FULL_NS.fetch_add(prof_now() - t0, std::sync::atomic::Ordering::Relaxed);
                return String::new();
            }
            let cstr = ((*tbl).v1_1.GetStringUTFChars)(self.env, r as jni_sys::jstring, std::ptr::null_mut());
            let s = if cstr.is_null() {
                String::new()
            } else {
                std::ffi::CStr::from_ptr(cstr).to_string_lossy().into_owned()
            };
            if !cstr.is_null() {
                ((*tbl).v1_1.ReleaseStringUTFChars)(self.env, r as jni_sys::jstring, cstr);
            }
            PROF_STATE_FULL_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            PROF_STATE_FULL_NS.fetch_add(prof_now() - t0, std::sync::atomic::Ordering::Relaxed);
            s
        }
    }

    fn is_solid_render(&self, pos: BlockPos) -> bool {
        let t0 = prof_now();
        let ivals = [
            Self::val_i(pos.x),
            Self::val_i(pos.y),
            Self::val_i(pos.z),
        ];
        let r = self.z_call(self.mids.is_solid_render, &ivals);
        PROF_SOLIDR_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        PROF_SOLIDR_NS.fetch_add(prof_now() - t0, std::sync::atomic::Ordering::Relaxed);
        r
    }

    /// freeze_top_layer per-column verdict (DecoDriver.freezeChecks): the
    /// packed y + shouldFreeze/shouldSnow/snowy-rewrite bitmask, evaluated by
    /// Java with the exact vanilla Biome methods on the live region.
    fn freeze_checks(&self, x: i32, z: i32) -> Option<i32> {
        if self.noup() || self.mids.freeze_checks.is_null() {
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [Self::val_i(x), Self::val_i(z)];
            let r = ((*tbl).v1_1.CallIntMethodA)(
                self.env,
                self.obj,
                self.mids.freeze_checks,
                ivals.as_ptr(),
            );
            if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                ((*tbl).v1_1.ExceptionClear)(self.env);
                return None;
            }
            Some(r)
        }
    }

    /// cont-157 DecoLevelExt override: batch-first, exact per-column fallback.
    fn freeze_checks_chunk(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        if let Some(v) = self.freeze_checks_batch_impl(ox, oz) {
            return Some(v);
        }
        let mut out = [0i32; 256];
        for (i, v) in out.iter_mut().enumerate() {
            *v = self.freeze_checks(ox + ((i & 15) as i32), oz + ((i >> 4) as i32))?;
        }
        Some(out)
    }

    /// cont-172 freeze v2: the LIVE MOTION_BLOCKING heights for the chunk
    /// (ox, oz) — one crossing, 256 getFirstAvailable values (the exact
    /// numbers freezeChecksBatch evaluates). None = old jar / failure.
    fn freeze_heights(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        if self.noup() || self.mids.freeze_heights.is_null() {
            static MID_NULL_LOGGED: std::sync::atomic::AtomicBool =
                std::sync::atomic::AtomicBool::new(false);
            if !MID_NULL_LOGGED.swap(true, std::sync::atomic::Ordering::Relaxed) {
                crate::ffi::log_warn(&format!(
                    "[freeze-diag] freezeHeights mid NULL={} noup={} (once)",
                    self.mids.freeze_heights.is_null(),
                    self.noup()
                ));
            }
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [Self::val_i(ox), Self::val_i(oz)];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.freeze_heights,
                ivals.as_ptr(),
            );
            if r.is_null() || ((*tbl).v1_2.ExceptionCheck)(self.env) {
                if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                    ((*tbl).v1_1.ExceptionClear)(self.env);
                }
                if !r.is_null() {
                    ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                }
                return None;
            }
            let p = ((*tbl).v1_1.GetIntArrayElements)(
                self.env,
                r as jni_sys::jintArray,
                std::ptr::null_mut(),
            );
            if p.is_null() {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let mut out = [0i32; 256];
            std::ptr::copy_nonoverlapping(p, out.as_mut_ptr(), 256);
            ((*tbl).v1_1.ReleaseIntArrayElements)(
                self.env,
                r as jni_sys::jintArray,
                p,
                jni_sys::JNI_ABORT,
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            Some(out)
        }
    }

    /// cont-172: batched biome climates for the native freeze verdicts —
    /// ONE crossing per unique-name batch: names in, flat f32 triples out
    /// (base temperature, temperatureModifier==FROZEN, hasPrecipitation).
    /// NaN base = the Java side could not resolve the name (registry miss).
    fn freeze_climates(&self, names: &[String]) -> Option<Vec<(f32, bool, bool)>> {
        if self.noup() || self.mids.freeze_climates.is_null() {
            return None;
        }
        let tbl = unsafe { *self.env };
        unsafe {
            let Some(arr) = self.new_string_array(names) else {
                return None;
            };
            let ivals = [Self::val_l(arr as jni_sys::jobject)];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.freeze_climates,
                ivals.as_ptr(),
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, arr as jni_sys::jobject);
            if r.is_null() || ((*tbl).v1_2.ExceptionCheck)(self.env) {
                if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                    ((*tbl).v1_1.ExceptionClear)(self.env);
                }
                if !r.is_null() {
                    ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                }
                return None;
            }
            let len = ((*tbl).v1_1.GetArrayLength)(self.env, r as jni_sys::jarray) as usize;
            if len != names.len() * 3 {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let p = ((*tbl).v1_1.GetFloatArrayElements)(
                self.env,
                r as jni_sys::jfloatArray,
                std::ptr::null_mut(),
            );
            if p.is_null() {
                ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
                return None;
            }
            let mut out = Vec::with_capacity(names.len());
            for i in 0..names.len() {
                let t = *p.add(i * 3);
                out.push((t, *p.add(i * 3 + 1) != 0.0, *p.add(i * 3 + 2) != 0.0));
            }
            ((*tbl).v1_1.ReleaseFloatArrayElements)(
                self.env,
                r as jni_sys::jfloatArray,
                p,
                jni_sys::JNI_ABORT,
            );
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            Some(out)
        }
    }

    /// Debug upcall: block registry key at pos (trace-only).
    fn state_name(&self, pos: BlockPos) -> String {
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
            ];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.state_name,
                ivals.as_ptr(),
            );
            if r.is_null() {
                return String::from("?");
            }
            let cstr = ((*tbl).v1_1.GetStringUTFChars)(self.env, r as jni_sys::jstring, std::ptr::null_mut());
            let s = if cstr.is_null() {
                String::from("?")
            } else {
                std::ffi::CStr::from_ptr(cstr).to_string_lossy().into_owned()
            };
            if !cstr.is_null() {
                ((*tbl).v1_1.ReleaseStringUTFChars)(self.env, r as jni_sys::jstring, cstr);
            }
            s
        }
    }
    fn tag_is(&self, pos: BlockPos, tag: &str) -> bool {
        let Some(js) = self.new_jstring(tag) else { return false };
        self.z_call(
            self.mids.tag_is,
            &[
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
                Self::val_l(js),
            ],
        )
    }
    fn name_is_solid(&self, name: &str) -> bool {
        // solidity of a written state's block name (overlay reads); cached per
        // name — the JVM parses the state string and asks BlockState.isSolid
        thread_local! {
            static CACHE: std::cell::RefCell<std::collections::HashMap<String, bool>> =
                std::cell::RefCell::new(std::collections::HashMap::new());
        }
        if let Some(v) = CACHE.with(|c| c.borrow().get(name).copied()) {
            return v;
        }
        let Some(js) = self.new_jstring(name) else { return false };
        let v = self.z_call(
            self.mids.name_is_solid,
            &[Self::val_l(js)],
        );
        CACHE.with(|c| c.borrow_mut().insert(name.to_string(), v));
        v
    }
    fn state_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        let Some(arr) = self.new_string_array(ids) else { return false };
        self.z_call(
            self.mids.state_is,
            &[
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
                Self::val_l(arr),
            ],
        )
    }
    /// Full member set of a block tag — the feed for the process-wide tag
    /// registry (features_snap::tag_registry_is): ONE crossing per tag
    /// replaces the per-cell tagIs upcalls inside the 26.3 ore rule tests
    /// ([ore-prof] top holder: tag=4.4ms/chunk, ~2 crossings x ~3K cells).
    /// None = no tagMembers mid (older jar) / the call failed — the caller
    /// keeps the per-cell bridge.
    fn tag_members(&self, tag: &str) -> Option<Vec<String>> {
        if self.noup() || self.mids.tag_members.is_null() {
            return None;
        }
        let Some(js) = self.new_jstring(tag) else {
            return None;
        };
        let tbl = unsafe { *self.env };
        unsafe {
            let ivals = [Self::val_l(js)];
            let r = ((*tbl).v1_1.CallObjectMethodA)(
                self.env,
                self.obj,
                self.mids.tag_members,
                ivals.as_ptr(),
            ) as jni_sys::jobjectArray;
            ((*tbl).v1_1.DeleteLocalRef)(self.env, js as jni_sys::jobject);
            if ((*tbl).v1_2.ExceptionCheck)(self.env) {
                ((*tbl).v1_2.ExceptionClear)(self.env);
                return None;
            }
            if r.is_null() {
                return None;
            }
            let len = ((*tbl).v1_1.GetArrayLength)(self.env, r as jni_sys::jarray) as usize;
            let mut out: Vec<String> = Vec::with_capacity(len);
            for i in 0..len {
                let el = ((*tbl).v1_1.GetObjectArrayElement)(self.env, r, i as jni_sys::jsize);
                if el.is_null() {
                    continue;
                }
                let c = ((*tbl).v1_1.GetStringUTFChars)(self.env, el as jni_sys::jstring, std::ptr::null_mut());
                if !c.is_null() {
                    out.push(std::ffi::CStr::from_ptr(c).to_string_lossy().into_owned());
                    ((*tbl).v1_2.ReleaseStringUTFChars)(self.env, el as jni_sys::jstring, c);
                }
                ((*tbl).v1_1.DeleteLocalRef)(self.env, el);
            }
            ((*tbl).v1_1.DeleteLocalRef)(self.env, r as jni_sys::jobject);
            Some(out)
        }
    }
    fn fluid_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        let Some(arr) = self.new_string_array(ids) else { return false };
        self.z_call(
            self.mids.fluid_is,
            &[
                Self::val_i(pos.x),
                Self::val_i(pos.y),
                Self::val_i(pos.z),
                Self::val_l(arr),
            ],
        )
    }
}

// ---------------------------------------------------------------------------
// JNI exports
// ---------------------------------------------------------------------------

use crate::ffi::sessions_lock_id;

/// Best-effort panic payload to string (String / &'static str / opaque).
fn panic_msg(p: &Box<dyn std::any::Any + Send>) -> String {
    if let Some(s) = p.downcast_ref::<String>() {
        s.clone()
    } else if let Some(s) = p.downcast_ref::<&str>() {
        (*s).to_string()
    } else {
        "opaque panic payload".to_string()
    }
}

/// decoBiomeFeaturesFull(ctx, String[] biomeNames, String[] joinedRefs) —
/// the FULL pack biome -> placed-refs union map, matching the Java
/// BiomeFilter source exactly (including biomes OUTSIDE possibleBiomes —
/// border positions sample neighbor biomes whose JSONs still list the
/// feature). joinedRefs[i] = "ref1\u{1}ref2..." (SOH-separated) or empty.
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoBiomeFeaturesFull(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    names: jobjectArray,
    joined: jobjectArray,
) {
    let tbl = *env;
    let read_arr = |arr: jobjectArray| -> Vec<String> {
        let mut out = Vec::new();
        unsafe {
            let len = ((*tbl).v1_1.GetArrayLength)(env, arr as jni_sys::jarray) as usize;
            for i in 0..len {
                let jo = ((*tbl).v1_1.GetObjectArrayElement)(env, arr, i as jni_sys::jsize);
                if jo.is_null() {
                    out.push(String::new());
                    continue;
                }
                let chars = ((*tbl).v1_1.GetStringUTFChars)(env, jo as jni_sys::jstring, std::ptr::null_mut());
                let s = if chars.is_null() {
                    String::new()
                } else {
                    std::ffi::CStr::from_ptr(chars).to_string_lossy().into_owned()
                };
                if !chars.is_null() {
                    ((*tbl).v1_1.ReleaseStringUTFChars)(env, jo as jni_sys::jstring, chars);
                }
                ((*tbl).v1_1.DeleteLocalRef)(env, jo);
                out.push(s);
            }
        }
        out
    };
    let names_v = read_arr(names);
    let refs_v = read_arr(joined);
    // GLOBAL (the chunk deco acquires any ctx from the pool — per-ctx storage
    // would leave the other ctxs with an empty map)
    let mut map = crate::features_snap::BIOME_FULL.write().unwrap();
    map.clear();
    for (i, name) in names_v.iter().enumerate() {
        if name.is_empty() {
            continue;
        }
        let refs: Vec<String> = refs_v
            .get(i)
            .map(|j| j.split('\u{1}').filter(|s| !s.is_empty()).map(|s| s.to_string()).collect())
            .unwrap_or_default();
        map.insert(name.clone(), refs);
    }
    drop(map);
    // cont-191: the handshake rewrote BIOME_FULL — invalidate the uid-set
    // bitsets (they would otherwise answer from the previous refs).
    crate::features_snap::BIOME_EPOCH.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
}

/// decoStates(ctx) -> String[] — distinct block state strings of the decoded
/// feature registry (first-appearance order, ops reference them by index).
/// Null when the ctx has no native deco engine.
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoStates(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
) -> jobjectArray {
    let tbl = *env;
    let guard = sessions_lock_id(ctx as i64);
    let Some(d) = guard.as_ref().and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref()) else {
        return std::ptr::null_mut();
    };
    let str_class = ((*tbl).v1_1.FindClass)(env, c"java/lang/String".as_ptr());
    if str_class.is_null() {
        return std::ptr::null_mut();
    }
    let arr = ((*tbl).v1_1.NewObjectArray)(env, d.state.states.len() as jni_sys::jsize, str_class, std::ptr::null_mut());
    if arr.is_null() {
        return std::ptr::null_mut();
    }
    for (i, name) in d.state.states.iter().enumerate() {
        let Ok(cstr) = std::ffi::CString::new(name.as_str()) else { continue };
        let js = ((*tbl).v1_1.NewStringUTF)(env, cstr.as_ptr());
        if js.is_null() {
            continue;
        }
        ((*tbl).v1_1.SetObjectArrayElement)(env, arr, i as jni_sys::jsize, js);
    }
    arr
}

/// decoPlan(ctx) -> String[][] — featuresPerStep: steps x placed feature
/// names in FeatureSorter order (index within a step = the vanilla i3 seed
/// index). Null when the ctx has no native deco engine.
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoPlan(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
) -> jobjectArray {
    let tbl = *env;
    let guard = sessions_lock_id(ctx as i64);
    let Some(d) = guard.as_ref().and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref()) else {
        return std::ptr::null_mut();
    };
    // outer component type must be String[] (ArrayStoreException otherwise)
    let str_class = ((*tbl).v1_1.FindClass)(env, c"java/lang/String".as_ptr());
    if str_class.is_null() {
        return std::ptr::null_mut();
    }
    let arr_class = ((*tbl).v1_1.FindClass)(env, c"[Ljava/lang/String;".as_ptr());
    if arr_class.is_null() {
        return std::ptr::null_mut();
    }
    let outer = ((*tbl).v1_1.NewObjectArray)(env, d.plan.steps.len() as jni_sys::jsize, arr_class, std::ptr::null_mut());
    if outer.is_null() {
        return std::ptr::null_mut();
    }
    for (s, names) in d.plan.steps.iter().enumerate() {
        let inner = ((*tbl).v1_1.NewObjectArray)(env, names.len() as jni_sys::jsize, str_class, std::ptr::null_mut());
        if inner.is_null() {
            return std::ptr::null_mut();
        }
        for (i, n) in names.iter().enumerate() {
            let Ok(cstr) = std::ffi::CString::new(n.as_str()) else { continue };
            let js = ((*tbl).v1_1.NewStringUTF)(env, cstr.as_ptr());
            if js.is_null() {
                continue;
            }
            ((*tbl).v1_1.SetObjectArrayElement)(env, inner, i as jni_sys::jsize, js);
        }
        ((*tbl).v1_1.SetObjectArrayElement)(env, outer, s as jni_sys::jsize, inner);
    }
    outer
}

/// decoChunkPlan(ctx, String[] regionBiomes, int[] out) -> int.
/// Union of the region biomes' features mapped to (step, index) runs, sorted
/// per step (vanilla IntArraySet + sort). out[2k] = step, out[2k+1] = index.
/// Returns the run count, -1 when out is too small.
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoChunkPlan(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    region_biomes: jobjectArray,
    out: jni_sys::jintArray,
) -> jint {
    let tbl = *env;
    let guard = sessions_lock_id(ctx as i64);
    let Some(d) = guard.as_ref().and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref()) else {
        return -1;
    };
    let n = ((*tbl).v1_1.GetArrayLength)(env, region_biomes as jni_sys::jarray) as usize;
    let mut biomes: Vec<String> = Vec::with_capacity(n);
    for i in 0..n {
        let js = ((*tbl).v1_1.GetObjectArrayElement)(env, region_biomes, i as jni_sys::jsize);
        if js.is_null() {
            continue;
        }
        let cstr = ((*tbl).v1_1.GetStringUTFChars)(env, js as jni_sys::jstring, std::ptr::null_mut());
        if cstr.is_null() {
            continue;
        }
        biomes.push(std::ffi::CStr::from_ptr(cstr).to_string_lossy().into_owned());
        ((*tbl).v1_1.ReleaseStringUTFChars)(env, js as jni_sys::jstring, cstr);
    }
    // cont-93 panic guard: a placement panic unwinding across this
    // extern "system" boundary aborts the JVM (run 41324500487 deco lanes
    // died silently exactly this way). Catch inside the sessions_lock scope
    // (no poisoning), log the payload, degrade to an empty plan — Java
    // decorates nothing this chunk but the server lives and the log names
    // the panic.
    let runs = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        chunk_plan(&d.plan, &d.biome_features, &biomes)
    })) {
        Ok(r) => r,
        Err(p) => {
            crate::ffi::log_warn(&format!(
                "deco: chunk_plan PANIC (chunk degrades to 0 runs): {}",
                panic_msg(&p)
            ));
            Vec::new()
        }
    };
    let olen = ((*tbl).v1_1.GetArrayLength)(env, out as jni_sys::jarray) as usize;
    if olen < runs.len() * 2 {
        return -1;
    }
    let ptr = ((*tbl).v1_2.GetPrimitiveArrayCritical)(env, out as jni_sys::jarray, std::ptr::null_mut());
    if ptr.is_null() {
        return -1;
    }
    let slice = std::slice::from_raw_parts_mut(ptr as *mut i32, olen);
    for (k, (step, idx)) in runs.iter().enumerate() {
        slice[k * 2] = *step as i32;
        slice[k * 2 + 1] = *idx as i32;
    }
    ((*tbl).v1_2.ReleasePrimitiveArrayCritical)(env, out as jni_sys::jarray, ptr, 0);
    runs.len() as jint
}

/// decoRunFeature(ctx, decoSeed, paperSeed, originX, originY, originZ, maxY,
/// step, gid, bridge, out) -> int ops. One master-loop feature run with the exact
/// vanilla seeding (Paper featureSeeds override when paperSeed != -1);
/// level-dependent queries go through the bridge upcalls. out: 5 i32 per op.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoRunFeature(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    deco_seed: jlong,
    paper_seed: jlong,
    origin_x: jint,
    origin_y: jint,
    origin_z: jint,
    max_y: jint,
    step: jint,
    gid: jint,
    bridge: jobject,
    out: jni_sys::jintArray,
) -> jint {
    if bridge.is_null() || out.is_null() {
        return -1;
    }
    let tbl = *env;
    let guard = sessions_lock_id(ctx as i64);
    let Some(d) = guard.as_ref().and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref()) else {
        return -1;
    };
    let Some(name) = d.plan.steps.get(step as usize).and_then(|v| v.get(gid as usize)) else {
        return -1;
    };
    let name = name.clone();
    // Hybrid delegate gate: a placed feature whose configured graph contains
    // ANY unsupported node (tree, vegetation_patch, ...) must run ENTIRELY on
    // the vanilla lane (Java PlacedFeature.placeWithBiomeCheck) — a partial
    // native run would desync that feature's own RNG stream. -2 = delegate.
    // Early exit BEFORE the JniLevel/bridge setup (cheap, no upcalls).
    if !crate::features_place::placed_fully_supported(&d.state.reg, &name, 0) {
        // cont-203 diag: why does this feature still ride the java lane?
        static DIAG_N: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);
        if DIAG_N.load(std::sync::atomic::Ordering::Relaxed) < 12
            && std::env::var("CRUS_DELEG_DIAG").as_deref() == Ok("1")
            && DIAG_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed) < 12
        {
            let reason = crate::features_place::deleg_unsupported_reason(&d.state.reg, &name);
            eprintln!(
                "[deleg-diag] {name}: {}",
                reason.unwrap_or_else(|| "unknown".into())
            );
        }
        return -2;
    }
    // NOTE: env may be attached to a worker thread; direct upcalls only.
    let Some(level) = JniLevel::new(env, bridge, &d.uid_names, origin_y, max_y) else {
        return -1;
    };
    // Chunk-scoped level: overlay (ALL of this chunk's feature writes) ->
    // lazy 3x3 section snapshot -> JNI bridge. The per-feature OverlayLevel
    // is gone: later features must see earlier features' writes (vanilla
    // setBlock is live) AND the point queries must not upcall per query —
    // the snapshot serves them natively (flags computed in Java).
    let ov: &std::cell::RefCell<crate::features_snap::OvSid> = &d.chunk_ov;
    let ov_cols: &std::cell::RefCell<crate::features_snap::OvColsStore> =
        &d.chunk_ov_cols;
    let ov_gen: &std::cell::Cell<u64> = &d.chunk_ov_gen;
    let snap: &std::cell::RefCell<crate::features_snap::SnapRegion> = &d.chunk_snap;
    let hms: &std::cell::RefCell<
        crate::features_snap::CoordMap<
            (i32, i32),
            Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>>,
        >,
    > = &d.chunk_hms;
    let zoom_seed = d.chunk_zoom_seed.get();
    let level_ref = &level;
    let run_loader: std::cell::Cell<u64> = std::cell::Cell::new(0);
    // A/B: sy-1..sy+1 batch prefetch (CRUS_SNAP_RANGE=1). MEASURED NEGATIVE on
    // the 2-core sandbox: the per-section Java build (~3.5-4.8us) dominates the
    // JNI crossing (~2us), so the 1.78x section overbuild (11013 built vs 6188
    // useful) costs more than the 1.7x fewer crossings save (loader 0.22-0.37ms
    // vs 0.14-0.20ms single). Kept for cross-hardware A/B only; default OFF.
    let snap_range = *SNAP_RANGE_ON.get_or_init(|| {
        std::env::var("CRUS_SNAP_RANGE").as_deref() == Ok("1")
    });
    let loader = |cx: i32, cz: i32, sec_y: i32| -> Option<std::sync::Arc<crate::features_snap::SnapSection>> {
        let t0 = prof_now();
        PROF_LOADER_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let r = if snap_range {
            let range = level_ref.snap_section_range(cx, cz, sec_y - 1, 3);
            let mut target: Option<std::sync::Arc<crate::features_snap::SnapSection>> = None;
            if let Some(bytes) = range {
                let mut s = snap.borrow_mut();
                let epoch = s.epoch.load(std::sync::atomic::Ordering::Relaxed);
                let mut p = 0usize;
                for _ in 0..3 {
                    if p + 4 > bytes.len() {
                        break;
                    }
                    let mut lb = [0u8; 4];
                    lb.copy_from_slice(&bytes[p..p + 4]);
                    let len32 = i32::from_le_bytes(lb);
                    p += 4;
                    if len32 <= 0 || len32 as usize > bytes.len() - p {
                        break; // absent (null build) / malformed — stop, stay lazy
                    }
                    let len = len32 as usize;
                    if let Some(sec) = crate::features_snap::parse_section(&bytes[p..p + len]) {
                        let sy = sec.sec_y;
                        if let Some(slot) = s.slot(cx, cz, sy) {
                            if sy == sec_y {
                                target = Some(std::sync::Arc::new(sec));
                            } else if s.secs[slot].is_none() {
                                s.secs[slot] = Some(crate::features_snap::SecSlot {
                                    stamp: epoch,
                                    sec: std::sync::Arc::new(sec),
                                });
                            }
                        }
                    }
                    p += len;
                }
            }
            target
        } else {
            let p0 = prof_now();
            let parsed = level_ref.snap_section(cx, cz, sec_y);
            PROF_PARSE_NS.fetch_add(prof_now() - p0, std::sync::atomic::Ordering::Relaxed);
            parsed.map(std::sync::Arc::new)
        };
        run_loader.set(run_loader.get() + (prof_now() - t0));
        r
    };
    let hm_loader = |cx: i32, cz: i32| -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>> {
        if let Some(cached) = hms.borrow().get(&(cx, cz)) {
            return cached.clone();
        }
        // the WG handshake must always succeed: 512 ints, O(1) Java
        let loaded = level_ref
            .heightmaps(cx, cz)
            .map(|v| std::sync::Arc::new(std::sync::Mutex::new(v)));
        if loaded.is_none() {
            static LOGGED: std::sync::atomic::AtomicU32 =
                std::sync::atomic::AtomicU32::new(0);
            let n = LOGGED.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            if n < 3 {
                crate::ffi::log_warn(&format!(
                    "[deco-hm] heightmaps handshake failed cx={cx} cz={cz} (fallback to per-column JNI)"
                ));
            }
        }
        hms.borrow_mut().insert((cx, cz), loaded.clone());
        loaded
    };
    let st_flags = |name: &str| -> Option<u8> {
        let idx = *d.state.state_index.get(name)?;
        d.state.state_flags.lock().unwrap().get(idx as usize).copied()
    };
    let flags_snap = d
        .flags_cache
        .borrow_mut()
        .get_or_insert_with(|| {
            std::sync::Arc::new(d.state.state_flags.lock().unwrap().clone())
        })
        .clone();
    let bio_loader = |cx: i32, cz: i32, sy: i32| {
        level_ref
            .bio_section(cx, cz, sy)
            .and_then(|b| crate::features_snap::parse_bio_section(&b))
    };
    // cont-236: survive-channel deco-start snapshot (gated; no-op otherwise).
    // First-batch/first-feature entry of the scope = the freeze point (the
    // plan phase reads biomes only, no writes).
    surv_capture(d, level_ref, &hm_loader, origin_x >> 4, origin_z >> 4);
    let surv_ref = d.chunk_surv.borrow();
    let chunk_level = crate::features_snap::ChunkLevel::new(
        level_ref,
        ov,
        ov_cols,
        ov_gen,
        snap,
        &loader,
        &hm_loader,
        &d.uid_names,
        &d.state.states,
        flags_snap,
        &d.chunk_ov_names,
        zoom_seed,
        &st_flags,
        // cont-186: the JNI loader reads the LIVE region — staleness is
        // semantically real (flushed feature writes reach it); no re-stamp.
        false,
        &d.biof_memo,
        Some(&bio_loader),
        // cont-236: the deco lane's survive channel reads the deco-start
        // frozen band (gated; None-equivalent behavior when un-armed).
        Some(&*surv_ref),
    );
    let olen = ((*tbl).v1_1.GetArrayLength)(env, out as jni_sys::jarray) as usize;
    if olen < 5 {
        return -1;
    }
    // GetPrimitiveArrayCritical: PIN the ops buffer (no copy). The old
    // GetIntArrayElements copied the 1.5MB buffer TO and BACK per feature —
    // 21818 features x 3MB traffic = ~65GB memcpy per 332-chunk pregen —
    // the dominant cost of the native deco path (17ms of the 21.6ms run
    // phase). Writes are short-lived (pin released at feature end).
    let ptr = ((*tbl).v1_2.GetPrimitiveArrayCritical)(env, out as jni_sys::jarray, std::ptr::null_mut());
    if ptr.is_null() {
        return -1;
    }
    let slice = std::slice::from_raw_parts_mut(ptr as *mut i32, olen);
    let t_run = prof_now();
    // cont-93 panic guard: run_feature_master is the largest unproven native
    // surface (feature placement). A panic here unwinds across the
    // extern "system" boundary = JVM abort (run 41324500487 deco lanes: the
    // JVM died silently right after the spawn backlog, both CRUS_NATIVE_DECO
    // lanes, reproducibly). Catch INSIDE the sessions_lock scope (no mutex
    // poisoning), release the pinned ops buffer, log the payload with the
    // feature name, return -1 — the Java loop skips the feature (the n<0
    // protocol branch) and the server lives.
    let run_res = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        run_feature_master(
            &d.state,
            &chunk_level,
            deco_seed as i64,
            if paper_seed == -1 { None } else { Some(paper_seed as i64) },
            BlockPos::new(origin_x as i32, origin_y as i32, origin_z as i32),
            &name,
            step as usize,
            gid as usize,
            slice,
        )
    }));
    let n = match run_res {
        Ok(n) => n,
        Err(p) => {
            // release the critical pin FIRST (an unreleased critical blocks
            // GC and can wedge the JVM a second way)
            ((*tbl).v1_2.ReleasePrimitiveArrayCritical)(env, out as jni_sys::jarray, ptr, 0);
            crate::ffi::log_warn(&format!(
                "deco: run_feature PANIC step={} gid={} feature={} (feature skipped, ops buffer stale): {}",
                step, gid, name,
                panic_msg(&p)
            ));
            return -1;
        }
    };
    let t_run_ns = prof_now() - t_run;
    PROF_RUNS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let rl = run_loader.get();
    PROF_LOADER_NS.fetch_add(rl, std::sync::atomic::Ordering::Relaxed);
    PROF_NATIVE_NS.fetch_add(
        t_run_ns.saturating_sub(rl),
        std::sync::atomic::Ordering::Relaxed,
    );
    // cont-190: gated with the batch lane (the same global-mutex tax; the
    // fallback lane is inactive in production but must stay symmetric)
    if prof_on() {
        if let Ok(mut m) = PROF_FEAT.lock() {
            let e = m.entry(name.clone()).or_insert((0, 0));
            e.0 += t_run_ns.saturating_sub(rl);
            e.1 += 1;
        }
    }
    ((*tbl).v1_2.ReleasePrimitiveArrayCritical)(env, out as jni_sys::jarray, ptr, 0);
    n as jint
}

/// decoRunBatch(ctx, decoSeed, paperSeed, originX, originY, originZ, maxY,
/// int[] runs, int nRuns, int startRun, bridge, int[] ops, int[] perRun,
/// int[] meta) -> int opsWritten.
///
/// S1 sub-batch (cont139, H4; kill-switch CRUS_S1_SUBBATCH is JAVA-side — this
/// entry exists unconditionally and is called only when the switch is ON):
/// expands CONSECUTIVE (step, gid) runs of the chunk plan in ONE JNI crossing
/// with the exact per-feature protocol (run_feature_staged = the
/// run_feature_master body; same seeding, same overlay evolution), writing all
/// ops into the shared pinned buffer. Stops at flush boundaries (meta[1]):
///   0 END      — all requested runs expanded
///   1 DELEGATE — runs[startRun+completed] is a vanilla delegate: Java applies
///                the batch, runs delegateVanilla + decoDelegateMark, resumes
///                at +1
///   2 FREEZE   — runs[startRun+completed] is freeze_top_layer with ops
///                pending: flush first; the feature runs at the NEXT call
///                start (opsWritten == 0 there) so its freezeChecks live-region
///                upcalls see the flushed region exactly like the old protocol
///   3 FULL     — ops buffer would overflow: the staged ops carry over in
///                DecoCtx.batch_carry (they are already in the overlay and
///                MUST be applied) and drain first on the next call
/// meta = [completedRuns, boundaryKind, opsWritten]; perRun[k] = ops of run
/// startRun+k (completed entries). Return: opsWritten, or -1 when the ctx /
/// arrays / bridge are unusable (Java falls back to the per-feature loop),
/// or -2 when a feature PANICKED mid-batch (meta carries the valid prefix;
/// Java applies it, skips the panicked run and continues).
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoRunBatch(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    deco_seed: jlong,
    paper_seed: jlong,
    origin_x: jint,
    origin_y: jint,
    origin_z: jint,
    max_y: jint,
    runs: jni_sys::jintArray,
    n_runs: jint,
    start_run: jint,
    bridge: jobject,
    out: jni_sys::jintArray,
    per_run: jni_sys::jintArray,
    meta: jni_sys::jintArray,
) -> jint {
    if bridge.is_null() || out.is_null() || runs.is_null() || per_run.is_null() || meta.is_null() {
        return -1;
    }
    if n_runs <= 0 || start_run < 0 || start_run >= n_runs {
        return -1;
    }
    // cont-201: the SIGPROF CPU sampler installs at the first deco batch —
    // this is the JNI lane every deco run (ore included) rides. DEFAULT OFF
    // (CRUS_PROF=1); idempotent; zero parity surface.
    crate::prof::maybe_install();
    // cont-214c self-heal: a leftover pending drop (the Java lane crashed
    // between decoRunBatch return and decoSnapTakeTouched) means the applies
    // may have already landed — drop the staged keys so no stale pool entry
    // survives the divergence.
    if crate::features_snap::snap_pool_enabled() {
        if let Some(d0) = sessions_lock_id(ctx as i64).as_ref().and_then(|m| m.get(&(ctx as i64))) {
            if let Some(c0) = d0.deco.as_ref() {
                if let Some((ns, keys)) = c0.pending_snap_drop.borrow_mut().take() {
                    crate::features_snap::snap_pool_drop_keys(ns, &keys);
                }
            }
        }
    }
    // cont-203: the S1 batch lane never called decoChunkBegin (the per-run
    // path's prof tick), so the OT=1 [ore-prof] diag never printed on batched
    // legs. Tick here (prof-gated, one fetch_add per batch call).
    prof_chunk_tick();
    let tbl = *env;
    let b_t0 = b_now();
    // cont-175: the sessions lock is held ONLY to resolve the ctx pointer —
    // the batch runs WITHOUT it (fill()'s stage B-263 pattern). Holding it
    // across the whole batch serialized every deco call against every other
    // ctx's JNI work: on the 2-core box the lock holder gets preempted by
    // the CPU-heavy fill workers, stretching ~1.5ms of native compute into
    // ~23ms of wall per body call, and the serialized chain reproduced the
    // window's FEATURES wave wall 1:1 (484 x ~32ms = 15.4s vs the measured
    // 15.68s wave — the [batch-kind] probe + [run-prof] native= split pinned
    // it). Safety: the fill() protocol verbatim — Box<Ctx> heap stability
    // (map rehash cannot dangle the pointer) + Java-side per-ctx exclusivity
    // (the deco pool locks serialize calls per ctx). No native re-entry can
    // happen inside a batch (delegates/freezes are boundaries; the level
    // upcalls resolve to pure Java).
    let d_ptr: *const crate::features_master::DecoCtx = {
        let guard = sessions_lock_id(ctx as i64);
        let Some(d) = guard.as_ref().and_then(|m| m.get(&(ctx as i64)))
            .and_then(|c| c.deco.as_ref()) else {
            return -1;
        };
        std::ptr::from_ref(d)
    };
    // cont-207 BDIAG: the call's thread-CPU span starts here (after the
    // sessions lock — lock wait is measured separately as b_t1-b_t0)
    let b_cpu0 = crate::features_master::thread_cpu_ns();
    let b_t1 = b_now();
    let d: &crate::features_master::DecoCtx = unsafe { &*d_ptr };
    // ---- read the requested (step, gid) run pairs -------------------------
    let run_pairs: Vec<(usize, usize)> = unsafe {
        let rlen = ((*tbl).v1_1.GetArrayLength)(env, runs as jni_sys::jarray) as usize;
        let want_end = (n_runs as usize).min(rlen / 2);
        if (start_run as usize) >= want_end {
            return -1;
        }
        let rp = ((*tbl).v1_2.GetPrimitiveArrayCritical)(env, runs as jni_sys::jarray, std::ptr::null_mut());
        if rp.is_null() {
            return -1;
        }
        let slice = std::slice::from_raw_parts(rp as *const i32, rlen);
        let mut v = Vec::with_capacity(want_end - start_run as usize);
        for k in start_run as usize..want_end {
            v.push((*slice.get_unchecked(k * 2) as usize, *slice.get_unchecked(k * 2 + 1) as usize));
        }
        ((*tbl).v1_2.ReleasePrimitiveArrayCritical)(env, runs as jni_sys::jarray, rp, 0);
        v
    };
    // ---- pin the output arrays -------------------------------------------
    let olen = ((*tbl).v1_1.GetArrayLength)(env, out as jni_sys::jarray) as usize;
    if olen < 6 {
        return -1;
    }
    let plen = ((*tbl).v1_1.GetArrayLength)(env, per_run as jni_sys::jarray) as usize;
    let mlen = ((*tbl).v1_1.GetArrayLength)(env, meta as jni_sys::jarray) as usize;
    if mlen < 3 {
        return -1;
    }
    let write_meta = |meta_ptr: *mut i32, completed: usize, kind: i32, written: usize| unsafe {
        // (closure bodies do not inherit the unsafe fn context — explicit block)
        *meta_ptr.add(0) = completed as i32;
        *meta_ptr.add(1) = kind;
        *meta_ptr.add(2) = written as i32;
    };
    // NOTE: env may be attached to a worker thread; direct upcalls only.
    let Some(level) = JniLevel::new(env, bridge, &d.uid_names, origin_y, max_y) else {
        return -1;
    };
    // Chunk-scoped level shared by the WHOLE batch (the old path re-created it
    // per feature): ov/snap/hms live in DecoCtx across the chunk either way —
    // the only per-feature state was the tag memo, whose (slot, paletteIdx)
    // keys stay valid across features of one batch (no epoch bumps and no
    // section reloads can happen inside a batch: delegates/freezes are
    // boundaries and the live region is frozen while ops are pending).
    let ov: &std::cell::RefCell<crate::features_snap::OvSid> = &d.chunk_ov;
    let ov_cols: &std::cell::RefCell<crate::features_snap::OvColsStore> =
        &d.chunk_ov_cols;
    let ov_gen: &std::cell::Cell<u64> = &d.chunk_ov_gen;
    let snap: &std::cell::RefCell<crate::features_snap::SnapRegion> = &d.chunk_snap;
    let hms: &std::cell::RefCell<
        crate::features_snap::CoordMap<
            (i32, i32),
            Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>>,
        >,
    > = &d.chunk_hms;
    let zoom_seed = d.chunk_zoom_seed.get();
    let level_ref = &level;
    let run_loader: std::cell::Cell<u64> = std::cell::Cell::new(0);
    // cont-214c: cross-batch SNAP_POOL reuse (CRUS_SNAP_POOL=1): the pool
    // serves the parsed section when no op-apply has touched it since the
    // last fetch (the decoSnapTakeTouched-before-apply protocol keeps pool
    // entries from outliving the Java state they mirror).
    let pool_on = crate::features_snap::snap_pool_enabled();
    let pool_ns = zoom_seed as u64;
    let loader = |cx: i32, cz: i32, sec_y: i32| -> Option<std::sync::Arc<crate::features_snap::SnapSection>> {
        let t0 = prof_now();
        PROF_LOADER_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let r = if pool_on {
            if let Some(hit) = crate::features_snap::snap_pool_get(pool_ns, cx, cz, sec_y) {
                if crate::features_snap::snap_pool_verify_on() {
                    // cont-214c VERIFY: re-fetch fresh and compare — the fresh
                    // section always wins (parity-preserving); the counters
                    // report whether the pool ever served a moved section.
                    match level_ref.snap_section(cx, cz, sec_y) {
                        Some(f) => {
                            if crate::features_snap::snap_sections_equal_pub(&f, &hit) {
                                crate::features_snap::SNAP_POOL_MATCH
                                    .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                                Some(hit)
                            } else {
                                crate::features_snap::SNAP_POOL_MISMATCH
                                    .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                                let a = std::sync::Arc::new(f);
                                crate::features_snap::snap_pool_put(
                                    pool_ns, cx, cz, sec_y, std::sync::Arc::clone(&a),
                                );
                                Some(a)
                            }
                        }
                        None => Some(hit),
                    }
                } else {
                    Some(hit)
                }
            } else {
                let p0 = prof_now();
                let parsed = level_ref.snap_section(cx, cz, sec_y);
                PROF_PARSE_NS.fetch_add(prof_now() - p0, std::sync::atomic::Ordering::Relaxed);
                parsed.map(|s| {
                    let a = std::sync::Arc::new(s);
                    crate::features_snap::snap_pool_put(pool_ns, cx, cz, sec_y, std::sync::Arc::clone(&a));
                    a
                })
            }
        } else {
            let p0 = prof_now();
            let parsed = level_ref.snap_section(cx, cz, sec_y);
            PROF_PARSE_NS.fetch_add(prof_now() - p0, std::sync::atomic::Ordering::Relaxed);
            parsed.map(std::sync::Arc::new)
        };
        run_loader.set(run_loader.get() + (prof_now() - t0));
        r
    };
    let hm_loader = |cx: i32, cz: i32| -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>> {
        if let Some(cached) = hms.borrow().get(&(cx, cz)) {
            return cached.clone();
        }
        let loaded = level_ref
            .heightmaps(cx, cz)
            .map(|v| std::sync::Arc::new(std::sync::Mutex::new(v)));
        if loaded.is_none() {
            static LOGGED: std::sync::atomic::AtomicU32 =
                std::sync::atomic::AtomicU32::new(0);
            let n = LOGGED.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            if n < 3 {
                crate::ffi::log_warn(&format!(
                    "[deco-hm] heightmaps handshake failed cx={cx} cz={cz} (fallback to per-column JNI)"
                ));
            }
        }
        hms.borrow_mut().insert((cx, cz), loaded.clone());
        loaded
    };
    let st_flags = |name: &str| -> Option<u8> {
        let idx = *d.state.state_index.get(name)?;
        d.state.state_flags.lock().unwrap().get(idx as usize).copied()
    };
    let flags_snap = d
        .flags_cache
        .borrow_mut()
        .get_or_insert_with(|| {
            std::sync::Arc::new(d.state.state_flags.lock().unwrap().clone())
        })
        .clone();
    let bio_loader = |cx: i32, cz: i32, sy: i32| {
        level_ref
            .bio_section(cx, cz, sy)
            .and_then(|b| crate::features_snap::parse_bio_section(&b))
    };
    // cont-236: survive-channel deco-start snapshot (gated; no-op otherwise).
    // The freeze point = the FIRST decoRunBatch entry of the scope
    // (decoChunkBegin lacks env/bridge; the plan phase reads biomes only, no
    // writes — so the first-batch entry IS the deco-start for every verdict
    // input of this scope; this chunk's own ops apply first at its batch end).
    surv_capture(d, level_ref, &hm_loader, origin_x >> 4, origin_z >> 4);
    let surv_ref = d.chunk_surv.borrow();
    let chunk_level = crate::features_snap::ChunkLevel::new(
        level_ref,
        ov,
        ov_cols,
        ov_gen,
        snap,
        &loader,
        &hm_loader,
        &d.uid_names,
        &d.state.states,
        flags_snap,
        &d.chunk_ov_names,
        zoom_seed,
        &st_flags,
        // cont-186: the JNI loader reads the LIVE region — staleness is
        // semantically real (flushed feature writes reach it); no re-stamp.
        false,
        &d.biof_memo,
        Some(&bio_loader),
        // cont-236: the deco lane's survive channel reads the deco-start
        // frozen band (gated; un-armed scope = verbatim fallthrough).
        Some(&*surv_ref),
    );
    let b_t2 = b_now();
    // cont-190: the 3 GetPrimitiveArrayCritical pins per batch call are GONE.
    // Reconciliation (leg190 B1, RP=0): [batch-t] runs-span 4.15ms/call vs
    // PROF_NATIVE core 0.33ms/call — the ONLY other content of the span is
    // the pin-enter x3 + release x3 (the profiler mutex is already gated
    // off), i.e. ~3.8ms/call of GC-locker/safepoint interplay x 1145 calls
    // = ~4.4s of the FEATURES wave. The ops/per_run buffers are now
    // thread-local Rust vecs flushed with ONE SetIntArrayRegion each (no
    // pin, no GC-locker); the 256KB copy (~30us) is noise against the
    // multi-ms pin stalls it removes. The meta int[3] is a stack local.
    // cont-200 per-run attribution: the per_run array carries (n, dt_us)
    // PAIRS now — 2 ints per run
    let per_len = plen.min(run_pairs.len() * 2);
    // borrow discipline: the RefMut guard cannot cross the `with` boundary, so
    // the resize happens inside and the slices are rebuilt from the (stable,
    // thread-local, never-resized-mid-call) heap storage via raw parts. The
    // buffers are per-thread; no Java callback re-enters decoRunBatch on this
    // thread inside the call (deco upcalls are level queries), so no resize
    // can invalidate the pointers while the core runs.
    let out_ptr = BATCH_OUT_BUF.with(|b| {
        let mut v = b.borrow_mut();
        if v.len() < olen {
            v.resize(olen, 0);
        }
        v.as_mut_ptr()
    });
    let per_ptr = BATCH_PER_BUF.with(|b| {
        let mut v = b.borrow_mut();
        if v.len() < per_len {
            v.resize(per_len, 0);
        }
        v.as_mut_ptr()
    });
    let slice = std::slice::from_raw_parts_mut(out_ptr, olen);
    let per_slice = std::slice::from_raw_parts_mut(per_ptr, per_len);
    let mut meta_buf = [0i32; 3];
    let t_run = prof_now();
    // E3 probe: clock-jump sanity — two back-to-back prof_now() reads
    let _ = prof_now();
    let anom_start = {
        let a = prof_now();
        let b = prof_now();
        b.saturating_sub(a)
    };
    let progress: std::cell::Cell<(usize, usize)> = std::cell::Cell::new((0, 0));
    // cont-93 panic discipline (same as decoRunFeature): a panic must not
    // unwind across the extern "system" boundary — catch inside, release the
    // pins, report the valid prefix (-2) so Java applies it, skips the
    // panicked run and continues.
    let run_res = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let mut carry = d.batch_carry.borrow_mut();
        crate::features_master::run_batch_core(
            &d.state,
            &chunk_level,
            deco_seed as i64,
            if paper_seed == -1 { None } else { Some(paper_seed as i64) },
            crate::features_placement::BlockPos::new(origin_x as i32, origin_y as i32, origin_z as i32),
            &d.plan,
            &run_pairs,
            0usize,
            slice,
            per_slice,
            &mut carry,
            &prof_now,
            &progress,
        )
    }));
    let res = match run_res {
        Ok(r) => r,
        Err(p) => {
            let (completed, written) = progress.get();
            write_meta(meta_buf.as_mut_ptr(), completed, 4, written);
            ((*tbl).v1_1.SetIntArrayRegion)(env, meta as jni_sys::jarray, 0, 3, meta_buf.as_ptr());
            ((*tbl).v1_1.SetIntArrayRegion)(
                env,
                per_run as jni_sys::jarray,
                0,
                (completed as jint).min(per_len as jint),
                per_slice.as_ptr(),
            );
            let out_ints = (written * 6).min(olen);
            ((*tbl).v1_1.SetIntArrayRegion)(env, out as jni_sys::jarray, 0, out_ints as jint, slice.as_ptr());
            crate::ffi::log_warn(&format!(
                "deco: run_batch PANIC after {completed} runs / {written} ops (prefix valid, run skipped): {}",
                panic_msg(&p)
            ));
            let b_tp = b_now();
            b_tick(b_t1 - b_t0, b_t2 - b_t1, b_tp - b_t2, b_tp - b_t0, 0, 0, 0, 0, 0, 0);
            return -2;
        }
    };
    let t_core_end = prof_now();
    let mut sumdt: u64 = 0;
    for (ops_n, ns) in res.per_run.iter() {
        let _ = ops_n;
        sumdt += *ns;
    }
    // per-run op counts were written into per_slice by the core as each run
    // completed (panic-consistent with meta[0]); meta carries the batch result
    write_meta(meta_buf.as_mut_ptr(), res.completed, res.boundary as i32, res.ops_written);
    let t_flush0 = prof_now();
    ((*tbl).v1_1.SetIntArrayRegion)(env, meta as jni_sys::jarray, 0, 3, meta_buf.as_ptr());
    ((*tbl).v1_1.SetIntArrayRegion)(
        env,
        per_run as jni_sys::jarray,
        0,
        ((res.completed as jint) * 2).min(per_len as jint),
        per_slice.as_ptr(),
    );
    let out_ints = (res.ops_written * 6).min(olen);
    ((*tbl).v1_1.SetIntArrayRegion)(env, out as jni_sys::jarray, 0, out_ints as jint, slice.as_ptr());
    let t_flush_end = prof_now();
    let t_run_ns = t_flush_end - t_run;
    let coreclock = t_core_end - t_run;
    let flush_ns = t_flush_end - t_flush0;
    let anom_ns = anom_start;
    PROF_RUNS.fetch_add(res.completed as u64, std::sync::atomic::Ordering::Relaxed);
    let rl = run_loader.get();
    PROF_LOADER_NS.fetch_add(rl, std::sync::atomic::Ordering::Relaxed);
    PROF_NATIVE_NS.fetch_add(
        t_run_ns.saturating_sub(rl),
        std::sync::atomic::Ordering::Relaxed,
    );
    // per-feature native wall attribution (same granularity as decoRunFeature)
    // cont-190: gated — the ungated global-mutex block was the batch tax (see
    // PROF_ON docs); RP=1 restores identical diagnostics.
    if prof_on() {
        let mut ridx = start_run as usize;
        if let Ok(mut m) = PROF_FEAT.lock() {
            for (ops_n, ns) in res.per_run.iter() {
                if let Some(&(step, gid)) = run_pairs.get(ridx - start_run as usize) {
                    if let Some(name) = d.plan.steps.get(step).and_then(|v| v.get(gid)) {
                        let e = m.entry(name.clone()).or_insert((0, 0));
                        e.0 += *ns;
                        e.1 += 1;
                    }
                }
                let _ = ops_n;
                ridx += 1;
            }
        }
    }
    let b_t3 = b_now();
    let b_cpu1 = crate::features_master::thread_cpu_ns();
    b_tick(b_t1 - b_t0, b_t2 - b_t1, b_t3 - b_t2, b_t3 - b_t0, flush_ns, coreclock, sumdt, anom_ns,
           b_cpu1.saturating_sub(b_cpu0), res.run_cpu_ns);
    // cont-214c: stage the batch's written sections (the ov keys — the exact
    // sections the Java apply is about to mutate). decoSnapTakeTouched drains
    // this BEFORE the Java apply and drops them from the SNAP_POOL, so a pool
    // entry can never outlive the Java state it mirrors.
    if pool_on {
        let ns = d.chunk_zoom_seed.get() as u64;
        // HashSet dedup — the ov accumulates the whole chunk's writes
        // (~2-3k keys by the last batch); a linear scan would cost ~0.3ms.
        // Key order = the loader/pool order (cx, cz, sec_y).
        let mut seen: std::collections::HashSet<(i32, i32, i32)> = Default::default();
        let mut keys: Vec<(i32, i32, i32)> = Vec::new();
        for &(x, y, z) in d.chunk_ov.borrow().keys() {
            let k = (x >> 4, z >> 4, y >> 4);
            if seen.insert(k) {
                keys.push(k);
            }
        }
        *d.pending_snap_drop.borrow_mut() = Some((ns, keys));
    }
    res.ops_written as jint
}

/// cont-212: Rust-callable passthrough to the decoRunBatch export — the deco
/// lane pool (deco_lane.rs) calls it VERBATIM on its attached threads with the
/// global-ref'd job arrays; the submit-side Java call site passes the same
/// arguments, so the batch body (and its parity surface) is unchanged.
#[allow(clippy::too_many_arguments)]
pub unsafe fn deco_run_batch_direct(
    env: *mut jni_sys::JNIEnv,
    ctx: jlong,
    deco_seed: jlong,
    paper_seed: jlong,
    ox: jint,
    oy: jint,
    oz: jint,
    max_y: jint,
    runs: jintArray,
    n_runs: jint,
    start_run: jint,
    bridge: jobject,
    out: jintArray,
    per_run: jintArray,
    meta: jintArray,
) -> jint {
    Java_com_planeta_crussty_ChunkGenNative_decoRunBatch(
        env,
        std::ptr::null_mut(),
        ctx,
        deco_seed,
        paper_seed,
        ox,
        oy,
        oz,
        max_y,
        runs,
        n_runs,
        start_run,
        bridge,
        out,
        per_run,
        meta,
    )
}

/// decoDecoSeed(levelSeed, originX, originZ) -> long — the vanilla chunk
/// decoration seed `l` (computed once per chunk; every feature re-seeds from it).
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoDecoSeed(
    _env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    level_seed: jlong,
    origin_x: jint,
    origin_z: jint,
) -> jlong {
    decoration_seed(level_seed as i64, origin_x as i32, origin_z as i32) as jlong
}

/// cont-236: arm the survive-channel deco-start snapshot for the chunk scope
/// (CRUS_SURVIVE_SNAP=1, default off = canon verbatim). Per scope: the
/// surface-band sections of the 3x3 neighborhood are serialized ONCE from
/// the live region and frozen for the whole chunk deco. The band range per
/// neighbor chunk = [min(of_wg, ws_wg)-1 .. max(ws_wg)+13] over its 256
/// columns from the WG heightmap handshake (candidates sit at/above the
/// surface, wet-feature candidates at the ocean floor; +13 covers the
/// placement spread and the below/above verdict reads). A chunk without a
/// heightmap handshake (not filled) contributes NO band — its survive reads
/// fall through to the container chain verbatim.
///
/// The freeze point = the FIRST decoRunBatch entry of the scope
/// (decoChunkBegin lacks env/bridge; the plan phase reads biomes only — no
/// writes — so the first-batch entry IS the deco-start for every verdict
/// input of this scope; this chunk's own ops apply first at its batch end).
unsafe fn surv_capture(
    d: &crate::features_master::DecoCtx,
    level: &JniLevel,
    hm_loader: &dyn Fn(i32, i32) -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>>,
    cx: i32,
    cz: i32,
) {
    if !crate::features_survive::snap_enabled() {
        return;
    }
    {
        let surv = d.chunk_surv.borrow();
        if surv.armed {
            return;
        }
    }
    let min_sec = level.min_y() >> 4;
    let n_sec = (((level.max_y() - level.min_y()) / 16) as i32).max(1);
    let mut bands: std::collections::HashMap<
        (i32, i32),
        Vec<(i32, std::sync::Arc<crate::features_snap::SnapSection>)>,
    > = Default::default();
    for dcx in -1..=1i32 {
        for dcz in -1..=1i32 {
            let (ncx, ncz) = (cx + dcx, cz + dcz);
            let Some(hm) = hm_loader(ncx, ncz) else { continue };
            let (lo, hi) = {
                let hmv = hm.lock().unwrap();
                if hmv.len() < 512 {
                    continue;
                }
                let (mut lo, mut hi) = (i32::MAX, i32::MIN);
                for i in 0..256usize {
                    let ws = hmv[i];
                    let of = hmv[256 + i];
                    lo = lo.min(of.min(ws) - 1);
                    hi = hi.max(ws + 13);
                }
                (lo, hi)
            };
            if lo == i32::MAX {
                continue;
            }
            let sec_lo = (lo >> 4).max(min_sec);
            let sec_hi = (hi >> 4).min(min_sec + n_sec - 1);
            let mut v = Vec::new();
            for sy in sec_lo..=sec_hi {
                if let Some(s) = level.snap_section(ncx, ncz, sy) {
                    v.push((sy, std::sync::Arc::new(s)));
                }
            }
            if !v.is_empty() {
                bands.insert((ncx, ncz), v);
            }
        }
    }
    let mut surv = d.chunk_surv.borrow_mut();
    surv.bands = bands;
    surv.armed = true;
}

/// decoChunkBegin(ctx, cx, cz, minSectionY) — reset the chunk-scoped overlay
/// + snapshot grid before the feature loop of chunk (cx, cz).
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoChunkBegin(
    _env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    cx: jint,
    cz: jint,
    min_sec_y: jint,
    zoom_seed: jlong,
) {
    prof_chunk_tick();
    let guard = sessions_lock_id(ctx as i64);
    if let Some(d) = guard
        .as_ref()
        .and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref())
    {
        d.chunk_ov.borrow_mut().clear();
        d.chunk_ov_names.borrow_mut().clear();
        d.chunk_ov_cols.borrow_mut().clear();
        d.chunk_ov_gen.set(d.chunk_ov_gen.get().wrapping_add(1));
        d.chunk_snap.borrow_mut().reset(cx, cz, min_sec_y);
        d.chunk_hms.borrow_mut().clear();
        // cont-236: the survive-scope never outlives its chunk (re-armed at
        // the first decoRunBatch of the NEW scope).
        d.chunk_surv.borrow_mut().clear();
        d.chunk_zoom_seed.set(zoom_seed);
        // S1 batch carry never outlives its chunk (a batch sequence aborted
        // mid-way — server stop / lane fallback — must not leak ops into the
        // next chunk's overlay bookkeeping)
        d.batch_carry.borrow_mut().clear();
    }
}

/// oreRunConfigured(ctx, rngLo, rngHi, cornerX, minY, cornerZ, maxY,
/// featX, featY, featZ, configuredName, bridge, out) -> int ops.
///
/// (cornerX, cornerZ) = the chunk origin block coords (the ops-rel base,
/// same as decoRunFeature's origin); (featX, featY, featZ) = the ABSOLUTE
/// FeaturePlaceContext.origin() — the position the vanilla placement
/// modifiers produced.
///
/// cont-99 front 3 (deco=0 ore takeover): the vanilla decorate loop runs in
/// Java and the placement modifiers (Count/InSquare/HeightRange/...) have
/// ALREADY consumed their draws from the shared WorldgenRandom by the time
/// OreFeature.place() is invoked on the swapped CrusstyOreFeature instance.
/// This entry expands ONLY the configured feature graph at the given origin,
/// continuing the Java RNG stream from the RAW Xoroshiro128PlusPlus engine
/// state (seedLo/seedHi read by reflection at place() entry). Everything else
/// mirrors decoRunFeature: per-run chunk scope (fresh overlay + lazy 3x3
/// snapshot — earlier ore/vanilla writes are applied to the live region
/// before this call and therefore visible), JNI upcalls for the rare
/// queries the snapshot cannot serve, ops as 6-i32 records.
///
/// Return protocols: n>=0 = ops written; -1 = ctx/bridge/env failure;
/// -3 = configured name absent from the native registry (the Java hook
/// falls back to super.place() — the Java RNG is untouched by this entry
/// in every non-success case, so the fallback is bit-exact).
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_oreRunConfigured(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    rng_lo: jlong,
    rng_hi: jlong,
    corner_x: jint,
    origin_y: jint,
    corner_z: jint,
    max_y: jint,
    feat_x: jint,
    feat_y: jint,
    feat_z: jint,
    configured: jstring,
    bridge: jobject,
    out: jni_sys::jintArray,
) -> jint {
    if bridge.is_null() || out.is_null() || configured.is_null() {
        return -1;
    }
    let tbl = *env;
    let guard = sessions_lock_id(ctx as i64);
    let Some(d) = guard.as_ref().and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref()) else {
        return -1;
    };
    // configured name -> utf8
    let clen = ((*tbl).v1_1.GetStringUTFLength)(env, configured) as usize;
    let cptr = ((*tbl).v1_1.GetStringUTFChars)(env, configured, std::ptr::null_mut());
    if cptr.is_null() {
        return -1;
    }
    let name = std::ffi::CStr::from_ptr(cptr as *const i8).to_string_lossy().into_owned();
    ((*tbl).v1_1.ReleaseStringUTFChars)(env, configured, cptr);
    let _ = clen;
    // -3: the native registry has no such feature (decode gap) — the Java
    // hook falls back to the vanilla expansion for this feature.
    // 26.3: the Java-side registry has NO configured layer — the hook binds
    // the FEATURE registry name ("minecraft:ore_dirt"), which is the PLACED
    // name for every ore. Accept both: configured names expand directly,
    // placed names resolve through reg.placed -> configured.
    let cfg_name = if d.state.reg.configured.contains_key(&name) {
        name.clone()
    } else {
        match d.state.reg.placed.get(&name) {
            Some(pd) if d.state.reg.configured.contains_key(&pd.feature) => {
                pd.feature.clone()
            }
            _ => return -3,
        }
    };
    let cfg_name = cfg_name.as_str();
    // per-run scope (deco=0 ore hook): between two ore place() calls the
    // vanilla decorate loop wrote non-ore features through the live region
    // and this hook's own earlier ops were applied Java-side. A stale
    // overlay would shadow those region writes for THIS run and a stale
    // snapshot would miss them entirely (canPlaceOre isAdjacentToAir drift)
    // — enforce the exactness contract here: fresh overlay + epoch bump +
    // fresh heightmaps every run. Idempotent with the Java-side
    // decoChunkBegin retarget (chunk change = same clears + snap.reset).
    d.chunk_ov.borrow_mut().clear();
    d.chunk_ov_names.borrow_mut().clear();
    d.chunk_ov_cols.borrow_mut().clear();
    d.chunk_ov_gen.set(d.chunk_ov_gen.get().wrapping_add(1));
    d.chunk_snap.borrow().bump_epoch();
    d.chunk_hms.borrow_mut().clear();
    let Some(level) = JniLevel::new(env, bridge, &d.uid_names, origin_y, max_y) else {
        return -1;
    };
    let ov: &std::cell::RefCell<crate::features_snap::OvSid> = &d.chunk_ov;
    let ov_cols: &std::cell::RefCell<crate::features_snap::OvColsStore> =
        &d.chunk_ov_cols;
    let ov_gen: &std::cell::Cell<u64> = &d.chunk_ov_gen;
    let snap: &std::cell::RefCell<crate::features_snap::SnapRegion> = &d.chunk_snap;
    let hms: &std::cell::RefCell<
        crate::features_snap::CoordMap<
            (i32, i32),
            Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>>,
        >,
    > = &d.chunk_hms;
    let zoom_seed = d.chunk_zoom_seed.get();
    let level_ref = &level;
    let run_loader = std::cell::Cell::new(0u64);
    let loader = |cx: i32, cz: i32, sec_y: i32| -> Option<std::sync::Arc<crate::features_snap::SnapSection>> {
        let t0 = prof_now();
        PROF_LOADER_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let p0 = prof_now();
        let parsed = level_ref.snap_section(cx, cz, sec_y);
        PROF_PARSE_NS.fetch_add(prof_now() - p0, std::sync::atomic::Ordering::Relaxed);
        run_loader.set(run_loader.get() + (prof_now() - t0));
        parsed.map(std::sync::Arc::new)
    };
    let hm_loader = |cx: i32, cz: i32| -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>> {
        if let Some(cached) = hms.borrow().get(&(cx, cz)) {
            return cached.clone();
        }
        let loaded = level_ref
            .heightmaps(cx, cz)
            .map(|v| std::sync::Arc::new(std::sync::Mutex::new(v)));
        hms.borrow_mut().insert((cx, cz), loaded.clone());
        loaded
    };
    let st_flags = |name: &str| -> Option<u8> {
        let idx = *d.state.state_index.get(name)?;
        d.state.state_flags.lock().unwrap().get(idx as usize).copied()
    };
    let flags_snap = d
        .flags_cache
        .borrow_mut()
        .get_or_insert_with(|| {
            std::sync::Arc::new(d.state.state_flags.lock().unwrap().clone())
        })
        .clone();
    let bio_loader = |cx: i32, cz: i32, sy: i32| {
        level_ref
            .bio_section(cx, cz, sy)
            .and_then(|b| crate::features_snap::parse_bio_section(&b))
    };
    let chunk_level = crate::features_snap::ChunkLevel::new(
        level_ref,
        ov,
        ov_cols,
        ov_gen,
        snap,
        &loader,
        &hm_loader,
        &d.uid_names,
        &d.state.states,
        flags_snap,
        &d.chunk_ov_names,
        zoom_seed,
        &st_flags,
        // cont-186: the JNI loader reads the LIVE region — staleness is
        // semantically real (flushed feature writes reach it); no re-stamp.
        false,
        &d.biof_memo,
        Some(&bio_loader),
        // cont-236: the ORE lane stays verbatim (survive reads ride the
        // container chain; the ore scope is per-placed-feature — the
        // deco-start freeze semantics belong to the deco lane only).
        None,
    );
    let olen = ((*tbl).v1_1.GetArrayLength)(env, out as jni_sys::jarray) as usize;
    if olen < 6 {
        return -1;
    }
    let ptr = ((*tbl).v1_2.GetPrimitiveArrayCritical)(env, out as jni_sys::jarray, std::ptr::null_mut());
    if ptr.is_null() {
        return -1;
    }
    let slice = std::slice::from_raw_parts_mut(ptr as *mut i32, olen);
    let t_run = prof_now();
    // same panic discipline as decoRunFeature (cont-93): a panic must not
    // unwind across the extern "system" boundary (JVM abort) — catch inside,
    // release the pin, log, return -1 (Java falls back to the vanilla
    // expansion with the untouched Java RNG).
    let run_res = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let mut rng = crate::features_rng::WorldgenRandom::from_state(
            rng_lo as i64,
            rng_hi as i64,
        );
        let pctx = crate::features_place::PlaceCtx {
            reg: &d.state.reg,
            level: &chunk_level,
            center_x: corner_x as i32,
            center_z: corner_z as i32,
            state_index: &d.state.state_index,
            uid_index: &d.state.uid_index,
            sid_table: &d.state.sid_table,
            uid_slot: std::cell::Cell::new(None),
            sid_slot: std::cell::Cell::new(None),
            ore_plan_slot: std::cell::RefCell::new(None),
            };
        let mut ops: Vec<crate::features_place::DecoOp> = Vec::new();
        let placed = crate::features_place::place_configured(
            &pctx,
            cfg_name,
            &mut rng,
            crate::features_placement::BlockPos::new(
                feat_x as i32,
                feat_y as i32,
                feat_z as i32,
            ),
            &mut ops,
            0,
        );
        let _ = placed;
        let mut n = 0usize;
        for op in &ops {
            if n * 6 + 5 >= slice.len() {
                break;
            }
            slice[n * 6] = op.x as i32;
            slice[n * 6 + 1] = op.y as i32;
            slice[n * 6 + 2] = op.z as i32;
            slice[n * 6 + 3] = op.state as i32;
            slice[n * 6 + 4] = op.flags as i32;
            slice[n * 6 + 5] = op.aux as i32;
            n += 1;
        }
        n as i32
    }));
    let n = match run_res {
        Ok(n) => n,
        Err(p) => {
            ((*tbl).v1_2.ReleasePrimitiveArrayCritical)(env, out as jni_sys::jarray, ptr, 0);
            crate::ffi::log_warn(&format!(
                "ore: run_configured PANIC feature={} (fallback to vanilla): {}",
                cfg_name,
                panic_msg(&p)
            ));
            return -1;
        }
    };
    let t_run_ns = prof_now() - t_run;
    PROF_RUNS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let rl = run_loader.get();
    PROF_LOADER_NS.fetch_add(rl, std::sync::atomic::Ordering::Relaxed);
    PROF_NATIVE_NS.fetch_add(t_run_ns.saturating_sub(rl), std::sync::atomic::Ordering::Relaxed);
    if let Ok(mut m) = PROF_FEAT.lock() {
        let e = m.entry(format!("ore:{cfg_name}")).or_insert((0, 0));
        e.0 += t_run_ns.saturating_sub(rl);
        e.1 += 1;
    }
    ((*tbl).v1_2.ReleasePrimitiveArrayCritical)(env, out as jni_sys::jarray, ptr, 0);
    n as jint
}

/// decoOpsDropped(ctx, coords, count) — ops the Java apply loop dropped
/// (postproc marks / unparseable states / out-of-range sections): remove
/// their pending-overlay entries so the chunk overlay stays exact (a phantom
/// entry would serve stale answers for the rest of the chunk — the old
/// per-feature overlay discarded them implicitly at feature end).
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoOpsDropped(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    coords: jintArray,
    count: jint,
) {
    if coords.is_null() || count <= 0 {
        return;
    }
    let tbl = *env;
    unsafe {
        let len = ((*tbl).v1_1.GetArrayLength)(env, coords as jni_sys::jarray) as usize;
        if len < (count as usize) * 3 {
            return;
        }
        let p = ((*tbl).v1_2.GetPrimitiveArrayCritical)(env, coords as jni_sys::jarray, std::ptr::null_mut());
        if p.is_null() {
            return;
        }
        let slice = std::slice::from_raw_parts(p as *const i32, len);
        let guard = sessions_lock_id(ctx as i64);
        if let Some(d) = guard
            .as_ref()
            .and_then(|m| m.get(&(ctx as i64)))
            .and_then(|c| c.deco.as_ref())
        {
            {
                let mut ov = d.chunk_ov.borrow_mut();
                let mut cols = d.chunk_ov_cols.borrow_mut();
                let mut dropped = 0u64;
                for k in 0..count as usize {
                    let (x, y, z) = (slice[k * 3], slice[k * 3 + 1], slice[k * 3 + 2]);
                    if ov.remove(&(x, y, z)).is_some() {
                        dropped += 1;
                    }
                    cols.drop_y(x, z, y);
                }
                // cont-229: overlay content mutated — invalidate the decode
                // slot generation (rare path, one store per call).
                if dropped > 0 {
                    d.chunk_ov_gen.set(d.chunk_ov_gen.get().wrapping_add(dropped));
                }
            }
            // revert the WG heightmap raise the dropped write may have caused
            // (the op never lands in the region — vanilla Heightmap.update
            // would never have seen it). Treat each dropped pos as a removal:
            // rescan down when it sat exactly at top-1. Rare path (drops are
            // zero in healthy runs) — correctness over speed.
            let st_flags = |name: &str| -> Option<u8> {
                let idx = *d.state.state_index.get(name)?;
                d.state.state_flags.lock().unwrap().get(idx as usize).copied()
            };
            let probe = |x: i32, y: i32, z: i32, mask: u8| -> Option<bool> {
                if let Some(&st) = d.chunk_ov.borrow().get(&(x, y, z)) {
                    // cont-218: the overlay stores the decoStates sid — the
                    // flag byte is the handshake entry at that index (the old
                    // st_flags-closure resolved the same index from the name)
                    return d
                        .state
                        .state_flags
                        .lock()
                        .unwrap()
                        .get(st as usize)
                        .copied()
                        .map(|f| f & mask != 0);
                }
                d.chunk_snap.borrow().flag(x, y, z, mask as u16)
            };
            let mut hms = d.chunk_hms.borrow_mut();
            for k in 0..count as usize {
                let (x, y, z) = (slice[k * 3], slice[k * 3 + 1], slice[k * 3 + 2]);
                let Some(Some(arc)) = hms.get_mut(&(x >> 4, z >> 4)) else {
                    continue;
                };
                let mut hm = arc.lock().unwrap();
                if hm.len() < 512 {
                    continue;
                }
                let min_y = d.chunk_snap.borrow().min_sec_y * 16;
                for (off, mask) in [(0usize, 1u8), (256, 2)] {
                    let idx = off + ((z & 15) as usize) * 16 + (x & 15) as usize;
                    let first = hm[idx];
                    if first - 1 != y {
                        continue;
                    }
                    let mut yy = y - 1;
                    let mut done = false;
                    while yy >= min_y {
                        match probe(x, yy, z, mask) {
                            Some(true) => {
                                hm[idx] = yy + 1;
                                done = true;
                                break;
                            }
                            Some(false) => yy -= 1,
                            None => break, // unsnapshotted: keep the frozen value
                        }
                    }
                    if !done && yy < min_y {
                        hm[idx] = min_y;
                    }
                }
            }
        }
        ((*tbl).v1_2.ReleasePrimitiveArrayCritical)(env, coords as jni_sys::jarray, p, jni_sys::JNI_ABORT);
    }
}

/// decoDelegateMark(ctx) — a vanilla delegate feature ran (its writes went
/// through the region directly, invisible to BOTH the overlay and the
/// snapshot). Clear the chunk overlay (its entries may be stale where the
/// delegate overwrote them; the flushed native writes live in the region and
/// come back via the reloaded snapshot), bump the snapshot epoch (stale
/// sections reload lazily on the next query) AND drop the cached WG
/// heightmaps (the region maps moved under them — vanilla updates the WG
/// heightmaps on every setBlock, so the next query re-handshakes with the
/// post-delegate values; the cont-56 0.555% judge residual).
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoDelegateMark(
    _env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
) {
    let guard = sessions_lock_id(ctx as i64);
    if let Some(d) = guard
        .as_ref()
        .and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref())
    {
        d.chunk_ov.borrow_mut().clear();
        d.chunk_ov_names.borrow_mut().clear();
        d.chunk_ov_cols.borrow_mut().clear();
        d.chunk_ov_gen.set(d.chunk_ov_gen.get().wrapping_add(1));
        d.chunk_snap.borrow().bump_epoch();
        d.chunk_hms.borrow_mut().clear();
        // cont-214c: the delegate wrote sections through the region directly —
        // flush the whole pool namespace (rare: 1 batch/window).
        if crate::features_snap::snap_pool_enabled() {
            crate::features_snap::snap_pool_clear_ns(d.chunk_zoom_seed.get() as u64);
        }
    }
}

/// decoSnapTakeTouched(ctx) -> int — the Java op-apply path drains the
/// pending written-section set (staged by decoRunBatch) and drops those
/// entries from the SNAP_POOL. MUST be called BEFORE applying the batch's
/// ops: the pool entry for a section must never outlive the Java state it
/// mirrors. Returns the dropped-key count, -1 on unknown ctx.
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoSnapTakeTouched(
    _env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
) -> jint {
    if !crate::features_snap::snap_pool_enabled() {
        return 0;
    }
    let guard = sessions_lock_id(ctx as i64);
    let Some(d) = guard
        .as_ref()
        .and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref())
    else {
        return -1;
    };
    let Some((ns, keys)) = d.pending_snap_drop.borrow_mut().take() else {
        return 0;
    };
    let n = keys.len() as jint;
    crate::features_snap::snap_pool_drop_keys(ns, &keys);
    n
}

/// decoSnapPoolClear(ctx) — flush the whole SNAP_POOL namespace (world) —
/// the safety hammer for paths whose region writes the pool cannot track
/// (vanilla delegate features). Cheap: the next fetches re-serialize.
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoSnapPoolClear(
    _env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
) -> jint {
    if !crate::features_snap::snap_pool_enabled() {
        return 0;
    }
    let guard = sessions_lock_id(ctx as i64);
    let Some(d) = guard
        .as_ref()
        .and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref())
    else {
        return -1;
    };
    crate::features_snap::snap_pool_clear_ns(d.chunk_zoom_seed.get() as u64);
    0
}

/// decoSetFlags(ctx, byte[] flags) — the decoStates handshake tail: one flag
/// byte per state string (bit0=isAir, bit1=blocksMotion), computed Java-side
/// from the resolved BlockStates. Feeds the WG heightmap update-on-write.
///
/// Q5 (cont-136): the flags FAN OUT to every ctx with a deco engine, not
/// just the addressed one. Pre-Q5 only the ctx that happened to run the
/// first chunk deco received the handshake (DecoDriver FLAGS_SENT one-shot)
/// — every other pool ctx kept all-zero flags, a latent ctx-dependent
/// divergence in the WG heightmap update-on-write (only observable for
/// air/blocksMotion writes landing exactly at top-1, which is why the A/B
/// judges never caught it). The dedicated deco pool (Q5) — and equally the
/// shared-pool kill-switch — requires all deco-capable ctxs to initialize
/// identically, so the handshake is world-global now. Ctxs with a different
/// states-table length (other worlds, other packs) are skipped; each world's
/// own first populate re-sends its own table before any of its deco runs.
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoSetFlags(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
    ctx: jlong,
    flags: jni_sys::jbyteArray,
) {
    let tbl = *env;
    let len = ((*tbl).v1_1.GetArrayLength)(env, flags as jni_sys::jarray) as usize;
    let guard = sessions_lock_id(ctx as i64);
    // addressed-ctx length check first (pre-existing warn keyed on the caller's ctx)
    if let Some(d) = guard
        .as_ref()
        .and_then(|m| m.get(&(ctx as i64)))
        .and_then(|c| c.deco.as_ref())
    {
        if len != d.state.states.len() {
            crate::ffi::log_warn(&format!(
                "[deco-flags] length mismatch: got {len}, want {} (flags ignored)",
                d.state.states.len()
            ));
            return;
        }
    }
    let Some(map) = guard.as_ref() else {
        return;
    };
    if len == 0 {
        return;
    }
    let p = ((*tbl).v1_1.GetByteArrayElements)(env, flags as jni_sys::jarray, std::ptr::null_mut());
    if p.is_null() {
        return;
    }
    let bytes = std::slice::from_raw_parts(p as *const u8, len);
    for c in map.values() {
        let Some(d) = c.deco.as_ref() else {
            continue;
        };
        if d.state.states.len() != len {
            continue;
        }
        d.state.state_flags.lock().unwrap().copy_from_slice(bytes);
        // cont-218: invalidate the ChunkLevel flags snapshot — a re-sent
        // table (second world / re-handshake) must not be shadowed by the
        // per-ctx Arc clone.
        d.flags_cache.borrow_mut().take();
    }
    ((*tbl).v1_1.ReleaseByteArrayElements)(
        env,
        flags as jni_sys::jarray,
        p as *mut i8,
        0,
    );
}

/// cont-222 window-scoped profiling mark: the measured-window arm calls this
/// (SyncGen burst add) — the SIGPROF sampler drops every sample collected so
/// far, so the offline histogram covers ONLY the measured window. No-op
/// unless CRUS_PROF=1 (goldens never set it — parity surface untouched).
#[no_mangle]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoProfMark(
    _env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
) {
    crate::prof::scope_reset();
}
