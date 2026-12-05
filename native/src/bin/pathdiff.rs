// pathdiff — does the strip-parallel fill path diverge from the serial one?
// Fills the same chunk twice with CRUS_FILL_THREADS_263 forced 1 then 2 and
// diffs the buffers. Run: cargo run --profile relfast --bin pathdiff
use crussty_chunkgen::ffi;

fn fill_with(id: i64, cx: i32, cz: i32, threads: &str) -> Box<[u16; 98304]> {
    std::env::set_var("CRUS_FILL_THREADS_263", threads);
    let mut buf = Box::new([0u16; 98304]);
    let rc = unsafe { ffi::crussty_chunkgen_fill(id, cx, cz, buf.as_mut_ptr(), 98304) };
    assert_eq!(rc, 0);
    buf
}

fn main() {
    let seed: i64 = 3257840388504953787;
    let id = ffi::ctx_new_bridge(seed, -64, 384, 63);
    assert!(id > 0);
    let (reg, _) = ffi::registry_parts(id);
    let a = fill_with(id, 40, 40, "1");
    let b = fill_with(id, 40, 40, "2");
    let mut diffs = 0;
    let mut shown = 0;
    for i in 0..98304usize {
        let va = a[i];
        let vb = b[i];
        if va != vb {
            diffs += 1;
            if shown < 10 {
                let y = (i / 256) as i32 - 64;
                let rem = i % 256;
                let z = rem / 16;
                let x = rem % 16;
                let na = reg.get(va as usize).map(|s| s.as_str()).unwrap_or("?");
                let nb = reg.get(vb as usize).map(|s| s.as_str()).unwrap_or("?");
                println!(
                    "diff at ({},{},{}) serial={va} ({na}) parallel={vb} ({nb})",
                    640 + x,
                    y,
                    640 + z
                );
                shown += 1;
            }
        }
    }
    println!("total diffs serial-vs-parallel: {diffs}");
    for probe in ["minecraft:bedrock", "minecraft:grass_block", "minecraft:air"] {
        let idp = reg.iter().position(|n| n == probe).unwrap_or(9999);
        let ca = a.iter().filter(|v| **v as usize == idp).count();
        let cb = b.iter().filter(|v| **v as usize == idp).count();
        println!("{probe}: serial={ca} parallel={cb}");
    }
}
