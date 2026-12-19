//! cont-212: native deco lane pool — decoRunBatch executes on attached native
//! lanes; the Java populate thread submits a job and parks on a condvar INSIDE
//! the same JNI crossing (submit+wait fused). This is the cont-211 "big plan"
//! (native-side wave overlap): the deco runs stop stretching on the 8-worker
//! desched (batch duty 34-38% -> lane duty ~90%+) and the lanes drain deco
//! batches of DIFFERENT chunks concurrently while the populate threads plan /
//! apply / park.
//!
//! Sequencing (parity-critical): the chunk loader reads the LIVE region
//! (cont-186 — flushed feature writes reach it), so batch k+1 of chunk C must
//! run AFTER batch k's ops were applied by the populate thread. The submit
//! call waits for the batch result before returning, which preserves the
//! per-chunk batch->apply->batch order exactly; batches of different chunks
//! (different ctx) may run on different lanes concurrently. The ctx is
//! exclusively owned by one chunk's deco pipeline at a time (the Java
//! decoAcquire pool lock — unchanged), so two lanes never touch one ctx.
//!
//! Parity surface: the lane calls the EXISTING decoRunBatch export verbatim
//! (same args, same ctx state machine incl. batch_carry, same upcalls). The
//! only behavioral difference is the thread the upcalls ride:
//!  - REG binding: every DecoDriver bridge method reads this.reg() = the REG
//!    ThreadLocal (cont-199 precedent: pool threads have no REG entry — the
//!    lane upcalls laneBind(region) before the batch and laneUnbind() after;
//!    DecoDriver is the bridge object and processes one chunk at a time).
//!  - Bridge method side effects are atomics (DecoStats) and threadlocal
//!    scratch buffers (SNAP_BUF/RANGE_BUF — per-lane lazily allocated, same
//!    sequential single-thread pattern as the populate thread).
//!
//! Ref discipline: the job's jobject arguments are LOCAL refs of the
//! submitting frame — they are promoted to global refs on submit and deleted
//! on the same (submitting) thread after the wait. The lane wraps each batch
//! in PushLocalFrame/PopLocalFrame so the local refs decoRunBatch and its
//! upcalls create die at the frame pop (on a Java-called native method the
//! frame pops at return; on a native-owned thread it never would).
//!
//! Gate: CRUS_DECO_OFFLOAD=<n> lanes (default 0 = off — the Java call site
//! falls back to the direct decoRunBatch call, today's behavior). Lanes are
//! attached once (AttachCurrentThreadAsDaemon) and live for the process.

use std::collections::{HashMap, VecDeque};
use std::sync::{Condvar, Mutex, OnceLock};

use jni_sys::{jint, jintArray, jlong, jobject};

pub struct LaneJob {
    pub ticket: u64,
    pub ctx: i64,
    pub deco_seed: i64,
    pub paper_seed: i64,
    pub ox: i32,
    pub oy: i32,
    pub oz: i32,
    pub max_y: i32,
    pub runs: jobject,
    pub n_runs: i32,
    pub start_run: i32,
    pub bridge: jobject,
    pub region: jobject,
    pub out: jobject,
    pub per_run: jobject,
    pub meta: jobject,
}

struct PoolState {
    queue: VecDeque<LaneJob>,
    done: HashMap<u64, i32>,
    jobs_done: u64,
    lane_busy_ns: u64,
    lane_start_ns: Option<std::time::Instant>,
    queue_peak: usize,
}

struct LanePool {
    st: Mutex<PoolState>,
    cv: Condvar,
    vm: *mut jni_sys::JavaVM,
    lanes: usize,
}

unsafe impl Send for LanePool {}
unsafe impl Sync for LanePool {}

static POOL: OnceLock<LanePool> = OnceLock::new();
static TICKET: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);

#[derive(Clone, Copy)]
struct VmPtr(*mut jni_sys::JavaVM);
unsafe impl Send for VmPtr {}

#[inline]
fn lane_count() -> usize {
    static N: OnceLock<usize> = OnceLock::new();
    *N.get_or_init(|| {
        std::env::var("CRUS_DECO_OFFLOAD")
            .ok()
            .and_then(|v| v.trim().parse::<usize>().ok())
            .unwrap_or(0)
            .min(4)
    })
}

fn lane_tick(state: &PoolState, lanes: usize) {
    if state.jobs_done > 0 && state.jobs_done % 200 == 0 {
        let busy = state.lane_busy_ns;
        let wall = state
            .lane_start_ns
            .map(|t| t.elapsed().as_nanos() as u64)
            .unwrap_or(0);
        eprintln!(
            "[crussty] [deco-lane] n={} lanes={} wall={:.1}ms busy={:.1}ms duty={:.1}% queue_peak={}",
            state.jobs_done,
            lanes,
            wall as f64 / 1e6,
            busy as f64 / 1e6,
            if wall > 0 { busy as f64 / wall as f64 * 100.0 } else { 0.0 },
            state.queue_peak,
        );
    }
}

fn init_pool(env: *mut jni_sys::JNIEnv) -> &'static LanePool {
    let mut created = false;
    let pool = POOL.get_or_init(|| {
        created = true;
        let n = lane_count();
        let mut vm: *mut jni_sys::JavaVM = std::ptr::null_mut();
        unsafe {
            let tbl = *env;
            ((*tbl).v1_1.GetJavaVM)(env, &mut vm);
        }
        LanePool {
            st: Mutex::new(PoolState {
                queue: VecDeque::new(),
                done: HashMap::new(),
                jobs_done: 0,
                lane_busy_ns: 0,
                lane_start_ns: if n > 0 { Some(std::time::Instant::now()) } else { None },
                queue_peak: 0,
            }),
            cv: Condvar::new(),
            vm,
            lanes: n,
        }
    });
    if created && pool.lanes > 0 {
        for i in 0..pool.lanes {
            let vm = VmPtr(pool.vm);
            let ok = std::panic::catch_unwind(move || {
                std::thread::Builder::new()
                    .name(format!("crus-deco-lane-{i}"))
                    .stack_size(16 * 1024 * 1024)
                    .spawn(move || lane_main(vm, i))
                    .is_ok()
            })
            .unwrap_or(false);
            if !ok {
                crate::ffi::log_warn(&format!("deco-lane: lane {i} spawn failed"));
            }
        }
        crate::ffi::log_warn(&format!("deco-lane: pool armed lanes={}", pool.lanes));
    }
    pool
}

/// The submit+wait entry. Java signature mirrors decoRunBatch plus the region
/// object at the end (cont-212 lane REG binding). Returns the same values as
/// decoRunBatch (opsWritten, -1 unusable, -2 panicked prefix).
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_planeta_crussty_ChunkGenNative_decoRunBatchOffload(
    env: *mut jni_sys::JNIEnv,
    _class: jni_sys::jclass,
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
    region: jobject,
) -> jint {
    if lane_count() == 0 {
        // Unarmed gate: identical behavior to today (direct call, this thread).
        return crate::features_jni::deco_run_batch_direct(
            env, ctx, deco_seed, paper_seed, ox, oy, oz, max_y, runs, n_runs, start_run, bridge,
            out, per_run, meta,
        );
    }
    let pool = init_pool(env);
    let tbl = *env;
    // promote the frame-local refs to global refs (the job outlives this
    // frame; refs are deleted HERE after the wait — same thread that made
    // them, per JNI discipline)
    let g_runs = ((*tbl).v1_1.NewGlobalRef)(env, runs as jobject);
    let g_bridge = ((*tbl).v1_1.NewGlobalRef)(env, bridge);
    let g_region = ((*tbl).v1_1.NewGlobalRef)(env, region);
    let g_out = ((*tbl).v1_1.NewGlobalRef)(env, out as jobject);
    let g_per = ((*tbl).v1_1.NewGlobalRef)(env, per_run as jobject);
    let g_meta = ((*tbl).v1_1.NewGlobalRef)(env, meta as jobject);
    if g_runs.is_null()
        || g_bridge.is_null()
        || g_region.is_null()
        || g_out.is_null()
        || g_per.is_null()
        || g_meta.is_null()
    {
        for g in [g_runs, g_bridge, g_region, g_out, g_per, g_meta] {
            if !g.is_null() {
                ((*tbl).v1_1.DeleteGlobalRef)(env, g);
            }
        }
        return -1;
    }
    let ticket = TICKET.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    {
        let mut st = pool.st.lock().unwrap();
        st.queue.push_back(LaneJob {
            ticket,
            ctx,
            deco_seed,
            paper_seed,
            ox,
            oy,
            oz,
            max_y,
            runs: g_runs,
            n_runs,
            start_run,
            bridge: g_bridge,
            region: g_region,
            out: g_out,
            per_run: g_per,
            meta: g_meta,
        });
        if st.queue.len() > st.queue_peak {
            st.queue_peak = st.queue.len();
        }
    }
    pool.cv.notify_one();
    // wait for THIS ticket (submit+wait fused: the populate thread parks on
    // the condvar — not runnable, no desched contribution)
    let result = {
        let mut st = pool.st.lock().unwrap();
        loop {
            if let Some(r) = st.done.remove(&ticket) {
                break r;
            }
            st = pool.cv.wait(st).unwrap();
        }
    };
    for g in [g_runs, g_bridge, g_region, g_out, g_per, g_meta] {
        ((*tbl).v1_1.DeleteGlobalRef)(env, g);
    }
    result
}

unsafe fn run_job_on_lane(env: *mut jni_sys::JNIEnv, job: &LaneJob) -> jint {
    let tbl = *env;
    // isolate the batch's local refs in their own frame (a native-owned
    // attached thread has no per-call frame pop)
    if ((*tbl).v1_2.PushLocalFrame)(env, 96) != 0 {
        ((*tbl).v1_1.ExceptionClear)(env);
        return -1;
    }
    let mut res: jint = -1;
    loop {
        // bind the chunk region into the LANE thread's DecoDriver.REG
        let cls = ((*tbl).v1_1.GetObjectClass)(env, job.bridge);
        if cls.is_null() {
            break;
        }
        let cname = b"laneBind\0";
        let csig = b"(Ljava/lang/Object;)V\0";
        let bind_mid = ((*tbl).v1_1.GetMethodID)(env, cls, cname.as_ptr() as *const i8, csig.as_ptr() as *const i8);
        if bind_mid.is_null() {
            ((*tbl).v1_1.DeleteLocalRef)(env, cls);
            break;
        }
        let args: [jni_sys::jvalue; 1] = [jni_sys::jvalue { l: job.region }];
        ((*tbl).v1_1.CallVoidMethodA)(env, job.bridge, bind_mid, args.as_ptr());
        ((*tbl).v1_1.DeleteLocalRef)(env, cls);
        if ((*tbl).v1_2.ExceptionCheck)(env) {
            ((*tbl).v1_1.ExceptionDescribe)(env);
            ((*tbl).v1_1.ExceptionClear)(env);
            break;
        }
        // the existing export, verbatim, on this lane thread
        res = crate::features_jni::deco_run_batch_direct(
            env,
            job.ctx,
            job.deco_seed,
            job.paper_seed,
            job.ox,
            job.oy,
            job.oz,
            job.max_y,
            job.runs as jintArray,
            job.n_runs,
            job.start_run,
            job.bridge,
            job.out as jintArray,
            job.per_run as jintArray,
            job.meta as jintArray,
        );
        // unbind (REG.remove on the lane thread)
        let cls2 = ((*tbl).v1_1.GetObjectClass)(env, job.bridge);
        if !cls2.is_null() {
            let cname2 = b"laneUnbind\0";
            let csig2 = b"()V\0";
            let ub = ((*tbl).v1_1.GetMethodID)(env, cls2, cname2.as_ptr() as *const i8, csig2.as_ptr() as *const i8);
            if !ub.is_null() {
                ((*tbl).v1_1.CallVoidMethodA)(env, job.bridge, ub, std::ptr::null());
            }
            ((*tbl).v1_1.DeleteLocalRef)(env, cls2);
        }
        if ((*tbl).v1_2.ExceptionCheck)(env) {
            // a pending exception here would poison the next call — report
            // once and clear (the batch result itself is still returned)
            ((*tbl).v1_1.ExceptionDescribe)(env);
            ((*tbl).v1_1.ExceptionClear)(env);
        }
        break;
    }
    ((*tbl).v1_2.PopLocalFrame)(env, std::ptr::null_mut());
    res
}

fn lane_main(vm: VmPtr, lane_id: usize) {
    // raw JVM pointer is not Send — the spawn site passes the Send wrapper
    let vm = vm.0;
    unsafe {
        let mut env: *mut jni_sys::JNIEnv = std::ptr::null_mut();
        // JavaVM = *const JNIInvokeInterface_; AttachCurrentThreadAsDaemon
        // takes (vm, *mut *mut c_void, args) — the env lands as a JNIEnv.
        let attach = (**vm).v1_4.AttachCurrentThreadAsDaemon;
        let env_slot = &mut env as *mut *mut jni_sys::JNIEnv as *mut *mut std::ffi::c_void;
        if attach(vm, env_slot, std::ptr::null_mut()) != 0 {
            crate::ffi::log_warn(&format!("deco-lane: lane {lane_id} attach failed"));
            return;
        }
        let pool = match POOL.get() {
            Some(p) => p,
            None => return,
        };
        loop {
            let t0 = std::time::Instant::now();
            let job = {
                let mut st = pool.st.lock().unwrap();
                loop {
                    match st.queue.pop_front() {
                        Some(j) => break j,
                        None => st = pool.cv.wait(st).unwrap(),
                    }
                }
            };
            // process OUTSIDE the pool lock (submitters must be able to park
            // and other lanes must be able to pop while this batch runs)
            let res = std::panic::catch_unwind(|| run_job_on_lane(env, &job))
                .unwrap_or(-1);
            let dt = t0.elapsed().as_nanos() as u64;
            {
                let mut st = pool.st.lock().unwrap();
                st.done.insert(job.ticket, res);
                st.jobs_done += 1;
                st.lane_busy_ns += dt;
                lane_tick(&st, pool.lanes);
            }
            pool.cv.notify_all();
        }
    }
}
