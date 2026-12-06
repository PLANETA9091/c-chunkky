//! cont-175 A/B: the SAME window through the deco tail, serial window fills
//! (CRUS_DECO_WINDOW_SERIAL=1 set by the caller env) vs the parallel pool —
//! byte equality of the FINAL fill buffers gates the batch.
use crussty_chunkgen::ffi;

fn fill_window(id: i64, base: i32, w: usize) -> Vec<Vec<u16>> {
    let mut out = vec![0u16; 98304];
    let mut bufs = Vec::new();
    for i in 0..w * w {
        let cx = (i % w) as i32 + base;
        let cz = (i / w) as i32 + base;
        let rc = unsafe { ffi::crussty_chunkgen_fill(id, cx, cz, out.as_mut_ptr(), 98304) };
        assert_eq!(rc, 0);
        bufs.push(out.clone());
    }
    bufs
}

fn main() {
    let seed = 3257840388504953787i64;
    // fresh process per lane (env is read lazily per turn_ops call, but the
    // ctx + caches must be independent) — the caller runs this twice.
    let id = ffi::ctx_new_bridge(seed, -64, 384, 63);
    assert!(id > 0);
    let bufs = fill_window(id, 40, 8);
    let tag = if std::env::var("CRUS_DECO_WINDOW_SERIAL").as_deref() == Ok("1") { "SERIAL" } else { "PARALLEL" };
    // checksum per chunk so the two lanes can diff outside
    for (i, b) in bufs.iter().enumerate() {
        let h: u64 = b.iter().map(|&v| (v as u64).wrapping_mul(0x9E3779B97F4A7C15).rotate_left((i % 64) as u32)).fold(0u64, |a, x| a.wrapping_add(x));
        println!("{tag} chunk{i} h={h:016x}");
    }
    unsafe { ffi::ctx_free(id) };
}
