// stripdiff — cont-195: is the pack263 strip-parallel fill path byte-exact
// vs the serial one on the SERVER engine (Gen263::new_pack + v263_fill_tail)?
// Asset loading copied verbatim from pack263probe.rs (the overlay scanner is
// load-bearing: the 26.3 overlays carry initial_density_without_jaggedness).
use crussty_chunkgen::ffi;
use crussty_chunkgen::fill263::Gen263;
use crussty_chunkgen::worldgen::Assets;
use std::path::Path;
use std::time::Instant;

const OUT_LEN: usize = 98304;
const PACK_FORMAT: i32 = 121;

struct Parsed {
    roots: Vec<String>,
    window: i32,
    wx: i32,
    wz: i32,
}

fn parse() -> Parsed {
    let args: Vec<String> = std::env::args().collect();
    let mut p = Parsed {
        roots: vec!["/tmp/pk_t".into(), "/tmp/pk_l".into()],
        window: 12,
        wx: 3000,
        wz: 3000,
    };
    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--window" => { p.window = args[i + 1].parse().unwrap(); i += 1; }
            "--wx" => { p.wx = args[i + 1].parse().unwrap(); i += 1; }
            "--wz" => { p.wz = args[i + 1].parse().unwrap(); i += 1; }
            other => p.roots.push(other.to_string()),
        }
        i += 1;
    }
    p
}

fn collect(root: &Path, dir: &Path, out: &mut Vec<(String, Vec<u8>)>) {
    if let Ok(rd) = std::fs::read_dir(dir) {
        for e in rd.flatten() {
            let p = e.path();
            if p.is_dir() {
                collect(root, &p, out);
            } else if p.extension().map(|x| x == "json").unwrap_or(false) {
                if let Ok(rel) = p.strip_prefix(root) {
                    let rel = rel.to_string_lossy().replace('\\', "/");
                    let Some(stripped) = rel.strip_prefix("data/") else { continue };
                    if let Ok(bytes) = std::fs::read(&p) {
                        out.push((stripped.to_string(), bytes));
                    }
                }
            }
        }
    }
}

fn active_overlays(root: &Path) -> Vec<(String, i32, i32)> {
    let mc = root.join("pack.mcmeta");
    let Ok(text) = std::fs::read_to_string(&mc) else { return Vec::new() };
    // minimal scanner: overlays.entries[].{directory,min_format,max_format}
    let mut out = Vec::new();
    let mut rest = text.as_str();
    let Some(pos) = rest.find("\"overlays\"") else { return out };
    rest = &rest[pos..];
    let Some(pos) = rest.find("\"entries\"") else { return out };
    rest = &rest[pos..];
    // each entry: { "directory": "...", "formats": [a,b], "min_format": a, "max_format": b }
    let bytes = rest.as_bytes();
    let mut i = 0;
    let mut cur_dir = String::new();
    let mut cur_min: i32 = 0;
    let mut cur_max: i32 = 0;
    let mut depth = 0i32;
    while i < bytes.len() {
        match bytes[i] {
            b'{' => depth += 1,
            b'}' => {
                depth -= 1;
                if depth == 0 && !cur_dir.is_empty() {
                    if PACK_FORMAT >= cur_min && PACK_FORMAT <= cur_max {
                        out.push((cur_dir.clone(), cur_min, cur_max));
                    }
                    cur_dir.clear();
                }
            }
            b'"' => {
                // read a string
                let start = i + 1;
                let mut j = start;
                while j < bytes.len() && bytes[j] != b'"' {
                    if bytes[j] == b'\\' { j += 1; }
                    j += 1;
                }
                let s = &rest[start..j];
                // look ahead for the colon and the value
                let after = &rest[j + 1..];
                let colon = after.find(':').map(|c| j + 1 + c).unwrap_or(j);
                let value_part = rest.get(colon + 1..).unwrap_or("");
                let vp_trim = value_part.trim_start();
                if s == "directory" {
                    cur_dir = value_part.trim_start().trim_start_matches('"').split('"').next().unwrap_or("").to_string();
                } else if s == "min_format" {
                    cur_min = vp_trim.split(|c: char| c == ',' || c == '}').next().and_then(|x| x.trim().parse::<i32>().ok()).unwrap_or(0);
                } else if s == "max_format" {
                    cur_max = vp_trim.split(|c: char| c == ',' || c == '}').next().and_then(|x| x.trim().parse::<i32>().ok()).unwrap_or(0);
                }
                i = j;
            }
            _ => {}
        }
        i += 1;
    }
    out
}

fn load_assets(roots: &[String]) -> crussty_chunkgen::worldgen::Assets {
    let mut assets = crussty_chunkgen::worldgen::Assets::new();
    let mut nfiles = 0usize;
    for r in roots {
        let root = Path::new(r);
        let mut order = vec![root.to_path_buf()];
        for (ov, min, max) in active_overlays(root) {
            let p = root.join(&ov);
            if p.is_dir() {
                eprintln!("pack {r}: overlay {ov} active (formats {min}..{max})");
                order.push(p);
            } else {
                eprintln!("pack {r}: overlay {ov} declared but missing on disk");
            }
        }
        for dir in &order {
            let mut files = Vec::new();
            collect(dir, dir, &mut files);
            files.sort();
            let mut n = 0;
            for (path, bytes) in files {
                let keep = path.contains("/worldgen/noise_settings/")
                    || path.contains("/worldgen/density_function/")
                    || path.contains("/worldgen/noise/")
                    || path.contains("/worldgen/biome/")
                    || path.ends_with("/dimension/overworld.json");
                if keep {
                    assets.insert(path, bytes);
                    n += 1;
                }
            }
            eprintln!("pack root {}: {} worldgen jsons", dir.display(), n);
            nfiles += n;
        }
    }
    eprintln!("merged assets: {nfiles} files");
    assets
}


fn main() {
    let args: Vec<String> = std::env::args().collect();
    let mut roots: Vec<String> = vec!["/tmp/pk_t".into(), "/tmp/pk_l".into()];
    let mut window = 12i32; let mut wx = 3000i32; let mut wz = 3000i32;
    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--window" => { window = args[i + 1].parse().unwrap(); i += 1; }
            "--wx" => { wx = args[i + 1].parse().unwrap(); i += 1; }
            "--wz" => { wz = args[i + 1].parse().unwrap(); i += 1; }
            other => roots.push(other.to_string()),
        }
        i += 1;
    }
    let seed: i64 = 3257840388504953787;
    let sea: i32 = 63;
    let assets = load_assets(&roots);
    let mut g = match Gen263::new_pack(seed, -64, 384, sea, &assets) {
        Ok(g) => g,
        Err(e) => { eprintln!("pack router build FAILED: {e}"); std::process::exit(1); }
    };
    let mut coords = Vec::new();
    for dx in 0..window { for dz in 0..window { coords.push((wx + dx, wz + dz)); } }
    let mut marks = Vec::new();
    std::env::set_var("CRUS_FILL_THREADS_263", "1");
    for &(cx, cz) in &coords {
        let mut buf = Box::new([0u16; OUT_LEN]);
        ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf, &mut marks);
        marks.clear();
    }
    std::env::set_var("CRUS_FILL_THREADS_263", "2");
    for &(cx, cz) in &coords {
        let mut buf = Box::new([0u16; OUT_LEN]);
        ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf, &mut marks);
        marks.clear();
    }
    std::env::set_var("CRUS_FILL_THREADS_263", "1");

    let mut ser: Vec<(Box<[u16; OUT_LEN]>, Vec<i64>)> = Vec::with_capacity(coords.len());
    let t0 = Instant::now();
    for &(cx, cz) in &coords {
        let mut buf = Box::new([0u16; OUT_LEN]);
        let mut mk = Vec::new();
        ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf, &mut mk);
        ser.push((buf, mk));
    }
    let ms1 = t0.elapsed().as_secs_f64() * 1000.0;

    std::env::set_var("CRUS_FILL_THREADS_263", "2");
    let mut par: Vec<(Box<[u16; OUT_LEN]>, Vec<i64>)> = Vec::with_capacity(coords.len());
    let t0 = Instant::now();
    for &(cx, cz) in &coords {
        let mut buf = Box::new([0u16; OUT_LEN]);
        let mut mk = Vec::new();
        ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf, &mut mk);
        par.push((buf, mk));
    }
    let ms2 = t0.elapsed().as_secs_f64() * 1000.0;
    std::env::set_var("CRUS_FILL_THREADS_263", "1");

    println!(
        "serial  {:.3} ms/ch | parallel(2 strips) {:.3} ms/ch (single thread, wall)",
        ms1 / coords.len() as f64,
        ms2 / coords.len() as f64
    );
    let mut bad_chunks = 0usize;
    let mut total_diffs = 0usize;
    for (k, (cx, cz)) in coords.iter().enumerate() {
        let (a, am) = &ser[k];
        let (b, bm) = &par[k];
        let mut d = 0usize;
        for i in 0..OUT_LEN { if a[i] != b[i] { d += 1; } }
        let md = am != bm;
        if d > 0 || md {
            bad_chunks += 1;
            total_diffs += d;
            println!("chunk ({cx},{cz}): voxel diffs={d} marks_differ={md}");
        }
    }
    println!("VERDICT: chunks={} bad_chunks={} total_voxel_diffs={}", coords.len(), bad_chunks, total_diffs);
    if bad_chunks == 0 {
        println!("STRIPS BYTE-EXACT on the pack263 server engine");
    }
}
