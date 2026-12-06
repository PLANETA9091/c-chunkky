//! cont-175 window model: the bridge fill's deco tail cost vs the sliding
//! 5x5 window. Pass 1 fills a fresh WxW window sequentially (cold caches,
//! the honest per-fill price the store pays); pass 2 refills the SAME
//! window (turns/terrain/grids caches warm — near-zero new terrain). The
//! gap between the passes is the window re-fill tax.
use crussty_chunkgen::ffi;

fn timed_pass(id: i64, base: i32, w: usize, out: &mut [u16; 98304], label: &str) {
    let t0 = std::time::Instant::now();
    for i in 0..w * w {
        let cx = (i % w) as i32 + base;
        let cz = (i / w) as i32 + base;
        let rc = unsafe { ffi::crussty_chunkgen_fill(id, cx, cz, out.as_mut_ptr(), 98304) };
        assert_eq!(rc, 0, "fill({cx},{cz}) = {rc}");
    }
    let dt = t0.elapsed().as_secs_f64() * 1e3 / (w * w) as f64;
    println!("{label}: {:.1} ms/fill ({}x{} window)", dt, w, w);
}

fn main() {
    let id = ffi::ctx_new(0xC0FFEE, -64, 384, 63);
    assert!(id > 0, "ctx_new");
    assert_eq!(unsafe { ffi::crussty_chunkgen_arm_carve_in_fill(1) }, 0, "arm");
    let mut buf: Vec<u16> = vec![0u16; 98304];
    let mut out: &mut [u16; 98304] = (&mut buf[..]).try_into().unwrap();
    timed_pass(id, 128, 8, &mut out, "pass1 cold");
    timed_pass(id, 128, 8, &mut out, "pass2 warm");
    // a far window on the same ctx: the caches hold pass-1 material; the
    // slide crosses into new terrain immediately
    timed_pass(id, 128, 8, &mut out, "pass3 same-again");
    unsafe { ffi::ctx_free(id) };
}
