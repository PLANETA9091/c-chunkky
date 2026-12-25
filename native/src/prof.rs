//! cont-201: self-written SIGPROF CPU sampler — the ore candidate-path
//! attribution tool (STATUS cont-200 NEXT #1).
//!
//! WHY: the ore bulk lives in the candidate path (~42µs/candidate × ~40.7k
//! candidates/window ≈ 1.7s lane) and its composition is unattributed:
//! perf is unavailable (sandbox paranoid=2), JFR's NativeMethodSample only
//! sees the top JNI frame (one blob for the whole .so), and Instant-pair
//! stage timers distort the very stages they measure under contention
//! (the cont-184 / cont-200b false-sharing lessons — per-iz atomic bumps
//! inflated orebody ×3, the OT=1 bioft read was inflated ×3 vs the real
//! BIOF-ID cut). A signal sampler costs ZERO on the measured path: the
//! kernel interrupts the thread, the handler stores one u64 (RIP) and
//! returns — ~2µs per 1ms of CPU time, no cache-line traffic on the
//! measured code's lines.
//!
//! DESIGN (async-signal-safety contract):
//! - glibc sigaction() with SA_SIGINFO: the handler reads RIP straight out
//!   of the ucontext (x86_64: uc_mcontext.gregs[REG_RIP] at uc+40+16*8) and
//!   stores it into a preallocated static ring via ONE relaxed fetch_add
//!   (1 kHz process-wide → no measurable contention). No allocation, no
//!   locks, no syscalls in the handler.
//! - ITIMER_PROF = process-wide CPU timer at 1 ms: the signal lands on
//!   whichever thread burned CPU — exactly the threads we want to price.
//!   Samples outside the module's own .so mapping (JVM/JIT/libc) are
//!   counted, not stored — the histogram is pure native composition.
//! - Flush happens OFF-signal: a batch-end hook in run_batch_core and an
//!   atexit registration write (pid, maps snapshot, raw RIP stream) to
//!   CRUS_PROF_OUT (default /tmp/crus_prof_<pid>.samples). Resolution and
//!   histogram are offline (scripts/resolve_samples.py, addr2line).
//! - DEFAULT OFF: installed only when CRUS_PROF=1 (the standing rule —
//!   every diagnostic rides an env gate; parity is untouched: the handler
//!   never writes game state and the sampler never runs in goldens).
//!
//! Resolution math (offline): sample RIP - <base of libcrussty_chunkgen.so
//! from the maps snapshot> → addr2line -f -C -e libcrussty_chunkgen.so.
//! relfast builds (lto=off, cg-units=16) keep symbols rich; fat-LTO
//! production .so inlines the path into one symbol and is useless here —
//! composition probes run on the relfast artifact by design.

use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};

/// ring capacity: 2^20 samples = ~17 CPU-minutes at 1 ms granularity.
const CAP: usize = 1 << 20;
static RING: [AtomicU64; CAP] = {
    #[allow(clippy::declare_interior_mutable_const)]
    const Z: AtomicU64 = AtomicU64::new(0);
    [Z; CAP]
};
static HEAD: AtomicUsize = AtomicUsize::new(0);
/// dropped samples (ring full) — must stay 0 for honest attribution.
static DROPPED: AtomicU64 = AtomicU64::new(0);
/// samples that landed OUTSIDE our .so (JVM/JIT/other) — count only.
static OUTSIDE: AtomicU64 = AtomicU64::new(0);
static SO_LO: AtomicU64 = AtomicU64::new(u64::MAX);
static SO_HI: AtomicU64 = AtomicU64::new(0);
static INSTALLED: AtomicU64 = AtomicU64::new(0);
/// cont-222 window-scoped profiling: how many ring samples were already
/// flushed/skipped when the window ARM fired. flush() starts from here —
/// everything sampled before the mark (boot, prewarm, staging) is excluded
/// from the output file, giving a pure measured-window histogram.
static FLUSHED: AtomicUsize = AtomicUsize::new(0);
/// set by scope_reset() — the resolve script keys on the file marker.
static MARKED: AtomicU64 = AtomicU64::new(0);

/// cont-230 diag: ctx/stack build counters snapshotted at the window ARM
/// (scope_reset fires from SyncGen burst-add on every burst arm — the LAST
/// arm of a leg is the measured window; the warmup arm re-snapshots and is
/// then superseded). jni_prof_snapshot prints the since-arm delta: the
/// measured window must show ZERO ctx/stack builds — any bump prices the
/// lazy per-window re-init the SIGPROF histogram catches (~46ms of asset
/// decode). u64::MAX = no mark yet → print 0.
pub static CTXB_ARM: [AtomicU64; 6] = [
    AtomicU64::new(u64::MAX),
    AtomicU64::new(u64::MAX),
    AtomicU64::new(u64::MAX),
    AtomicU64::new(u64::MAX),
    AtomicU64::new(u64::MAX),
    AtomicU64::new(u64::MAX),
];

/// since-arm delta for ctxb counter `idx` (0 when the window never armed —
/// keeps the goldens' stats line stable).
pub fn ctxb_since_arm(idx: usize) -> u64 {
    let at = CTXB_ARM[idx].load(Ordering::Relaxed);
    if at == u64::MAX {
        return 0;
    }
    let now = match idx {
        0 => crate::ffi::CTX_NEW_N.load(Ordering::Relaxed),
        1 => crate::ffi::CTX_NEW_ASSETS_N.load(Ordering::Relaxed),
        2 => crate::ffi::V263_BUILD_N.load(Ordering::Relaxed),
        3 => crate::ffi::DECO_REG_BUILD_N.load(Ordering::Relaxed),
        4 => crate::ffi::BRIDGE_STATE_N.load(Ordering::Relaxed),
        _ => crate::ffi::TERR_INTO_N.load(Ordering::Relaxed),
    };
    now.saturating_sub(at)
}

const SIGPROF: i32 = 27;
const ITIMER_PROF: i32 = 2;
const SA_SIGINFO: i32 = 0x4;
const SA_RESTART: i32 = 0x1000_0000;

#[repr(C)]
struct SigAction {
    handler: usize, // sa_sigaction(int, *mut SigInfo, *mut ucontext)
    sa_mask: [u64; 16], // sigset_t = 1024 bits
    sa_flags: i32,
    sa_restorer: usize,
}
#[repr(C)]
struct TimeVal {
    tv_sec: i64,
    tv_usec: i64,
}
#[repr(C)]
struct ITimerVal {
    interval: TimeVal,
    value: TimeVal,
}

extern "C" {
    fn sigaction(signum: i32, act: *const SigAction, old: *mut SigAction) -> i32;
    fn setitimer(which: i32, new: *const ITimerVal, old: *mut ITimerVal) -> i32;
    fn atexit(f: extern "C" fn()) -> i32;
}

/// the signal handler: read RIP from the ucontext, store it, return.
/// x86_64 Linux ucontext_t: uc_flags(8) uc_link(8) uc_stack(24) uc_mcontext;
/// mcontext_t.gregs starts at +0, REG_RIP = index 16 → uc + 40 + 128 = uc+168.
unsafe extern "C" fn on_prof(_sig: i32, _info: *mut u64, uctx: *mut u64) {
    let rip = *uctx.add(21); // 21 * 8 = 168 bytes
    let lo = SO_LO.load(Ordering::Relaxed);
    let hi = SO_HI.load(Ordering::Relaxed);
    if rip < lo || rip >= hi {
        OUTSIDE.fetch_add(1, Ordering::Relaxed);
        return;
    }
    let slot = HEAD.fetch_add(1, Ordering::Relaxed);
    if slot < CAP {
        RING[slot].store(rip, Ordering::Relaxed);
    } else {
        DROPPED.fetch_add(1, Ordering::Relaxed);
    }
}

/// parse /proc/self/maps, find OUR .so's mapping range.
/// maps line: "<lo>-<hi> <perms> <off> <dev> <inode> <path>" — perms is the
/// SECOND field (nth(0) of rest); a file usually maps in several segments —
/// take the full span (min lo, max hi) so the in-handler range check keeps
/// every sample that lands anywhere in the module.
fn find_so_range() -> (u64, u64) {
    let self_so = std::env::var("CRUS_PROF_SO").unwrap_or_default();
    let maps = std::fs::read_to_string("/proc/self/maps").unwrap_or_default();
    let mut lo = u64::MAX;
    let mut hi = 0u64;
    for line in maps.lines() {
        let Some((range, rest)) = line.split_once(' ') else { continue };
        let fields: Vec<&str> = rest.split_whitespace().collect();
        if fields.len() < 5 {
            continue;
        }
        let perms = fields[0];
        let _ = perms; // span uses every segment of the file (see doc above)
        let named = self_so.is_empty()
            && (line.contains("libcrussty_chunkgen.so")
                || line.contains("libcentities_module.so"));
        let env_named = !self_so.is_empty() && line.contains(&self_so);
        if named || env_named {
            if let Some((a, b)) = range.split_once('-') {
                if let (Ok(a), Ok(b)) = (
                    u64::from_str_radix(a, 16),
                    u64::from_str_radix(b, 16),
                ) {
                    lo = lo.min(a);
                    hi = hi.max(b);
                }
            }
        }
    }
    (lo, hi)
}

/// install when CRUS_PROF=1. Called once from cplugin_init (and every .so
/// that wants a profile of its own native lane).
pub fn maybe_install() {
    if INSTALLED.load(Ordering::Relaxed) != 0 {
        return;
    }
    let on = std::env::var("CRUS_PROF").map(|v| v.trim() == "1").unwrap_or(false);
    if !on {
        return;
    }
    INSTALLED.store(1, Ordering::Relaxed);
    let (lo, hi) = find_so_range();
    if hi == 0 {
        eprintln!("[c-prof] CRUS_PROF=1 but the module .so range was not found in maps — sampler NOT installed");
        return;
    }
    SO_LO.store(lo, Ordering::Relaxed);
    SO_HI.store(hi, Ordering::Relaxed);
    unsafe {
        let act = SigAction {
            handler: on_prof as usize,
            sa_mask: [0; 16],
            sa_flags: SA_SIGINFO | SA_RESTART,
            sa_restorer: 0, // glibc's sigaction() installs its own restorer
        };
        if sigaction(SIGPROF, &act, std::ptr::null_mut()) != 0 {
            eprintln!("[c-prof] sigaction(SIGPROF) failed — sampler NOT installed");
            return;
        }
        // 1 ms process-CPU interval
        let it = ITimerVal {
            interval: TimeVal { tv_sec: 0, tv_usec: 1000 },
            value: TimeVal { tv_sec: 0, tv_usec: 1000 },
        };
        if setitimer(ITIMER_PROF, &it, std::ptr::null_mut()) != 0 {
            eprintln!("[c-prof] setitimer(ITIMER_PROF) failed — sampler NOT installed");
            return;
        }
        atexit(flush_atexit);
    }
    eprintln!(
        "[c-prof] SIGPROF sampler installed: .so range {:#x}-{:#x}, 1ms ITIMER_PROF, out={}",
        lo,
        hi,
        out_path()
    );
}

fn out_path() -> String {
    std::env::var("CRUS_PROF_OUT").unwrap_or_else(|_| {
        format!("/tmp/crus_prof_{}.samples", std::process::id())
    })
}

extern "C" fn flush_atexit() {
    flush("atexit");
}

/// write the un-flushed sample tail (raw RIPs, one hex per line) + a maps
/// snapshot on the first flush. Called from run_batch_core batch end (when
/// the ring is half full) and at exit.
pub fn maybe_flush(why: &str) {
    if INSTALLED.load(Ordering::Relaxed) == 0 {
        return;
    }
    if HEAD.load(Ordering::Relaxed) > CAP / 2 {
        flush(why);
    }
}

/// cont-222 window-scoped profiling: drop every sample collected so far and
/// append the file marker. Called from the decoProfMark JNI export at the
/// measured-window arm (SyncGen burst add). No-op unless the sampler runs
/// (goldens never set CRUS_PROF — parity surface untouched).
pub fn scope_reset() {
    if INSTALLED.load(Ordering::Relaxed) == 0 {
        return;
    }
    // cont-230: snapshot the ctx/stack build counters at the ARM — the
    // since-arm deltas (jni_prof ctxb_since[...]) price the measured window.
    let arm = [
        crate::ffi::CTX_NEW_N.load(Ordering::Relaxed),
        crate::ffi::CTX_NEW_ASSETS_N.load(Ordering::Relaxed),
        crate::ffi::V263_BUILD_N.load(Ordering::Relaxed),
        crate::ffi::DECO_REG_BUILD_N.load(Ordering::Relaxed),
        crate::ffi::BRIDGE_STATE_N.load(Ordering::Relaxed),
        crate::ffi::TERR_INTO_N.load(Ordering::Relaxed),
    ];
    for (i, v) in arm.iter().enumerate() {
        CTXB_ARM[i].store(*v, Ordering::Relaxed);
    }
    // flush whatever was sampled so far — the FIRST flush also writes the
    // so_range header + maps snapshot the resolver needs;
    flush("scope-pre");
    // then skip everything collected so far (boot, prewarm, staging)
    let head = HEAD.load(Ordering::Relaxed);
    FLUSHED.store(head.min(CAP), Ordering::Relaxed);
    MARKED.fetch_add(1, Ordering::Relaxed);
    let path = out_path();
    use std::io::Write;
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(&path) {
        let _ = writeln!(f, "# crus-prof scope_reset head={}", head.min(CAP));
        let _ = f.flush();
    }
}

pub fn flush(why: &str) {
    if INSTALLED.load(Ordering::Relaxed) == 0 {
        return;
    }
    let head = HEAD.load(Ordering::Relaxed);
    let taken = head.min(CAP);
    // collect the NEW tail only (FLUSHED marker tracks what we already wrote)
    let from = FLUSHED.load(Ordering::Relaxed);
    if taken <= from {
        return;
    }
    let mut buf = String::with_capacity((taken - from) * 10 + 256);
    for i in from..taken {
        buf.push_str(&format!("{:x}\n", RING[i].load(Ordering::Relaxed)));
    }
    FLUSHED.store(taken, Ordering::Relaxed);
    let path = out_path();
    use std::io::Write;
    let mut f = std::fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(&path)
        .expect("c-prof flush open");
    if from == 0 {
        let _ = writeln!(f, "# crus-prof flush={why} so_range={:x}-{:x}", SO_LO.load(Ordering::Relaxed), SO_HI.load(Ordering::Relaxed));
        let _ = f.write_all(std::fs::read("/proc/self/maps").unwrap_or_default().as_slice());
        let _ = writeln!(f, "# --- samples ---");
    }
    let _ = f.write_all(buf.as_bytes());
    let _ = f.flush();
    eprintln!(
        "[c-prof] flush({why}): {} samples (head={taken}, outside={}, dropped={})",
        taken - from,
        OUTSIDE.load(Ordering::Relaxed),
        DROPPED.load(Ordering::Relaxed)
    );
}
