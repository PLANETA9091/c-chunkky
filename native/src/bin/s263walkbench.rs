// s263walkbench — cont-173 isolated surface-tail measurement: the same .so
// walks the same real chunks through the FAST VM and the cont-89 legacy VM
// (apply_surface263_mode override), alternating legs to cancel drift.
// No JVM, no scheduler noise — the clean per-chunk cost of the 26.3 tail.
use crussty_chunkgen::biomes::BiomeSourceData;

fn main() {
    let seed: i64 = 3257840388504953787;
    let (min_y, height, sea) = (-64i32, 384i32, 63i32);
    let iters: u32 = std::env::args()
        .nth(1)
        .and_then(|s| s.parse().ok())
        .unwrap_or(6);
    let mut g = crussty_chunkgen::fill263::Gen263::new(seed, min_y, height, sea);
    let src = BiomeSourceData::from_params263(include_str!("../params263_overworld.json"))
        .expect("preset parse");
    let biomes = std::sync::Arc::new(crussty_chunkgen::biome263::BiomeState263 {
        src,
        climate: g.climate.clone(),
        y_invariant: [true, true, true, true, false, true],
    });
    let mut sf = crussty_chunkgen::surface263::build_surface263(seed, min_y, height, 8, sea, Some(&biomes))
        .expect("surface build");
    sf.cfg.ids = (0..sf.cfg.states.len() as u16).collect();
    let factory = crussty_chunkgen::surface::root_factory(seed);
    sf.cfg.bandlands = crussty_chunkgen::surface::generate_bands(&sf.cfg, &factory);
    sf.cfg.prog = crussty_chunkgen::surface::compile_program(&sf.cfg);
    let nb = biomes.src.biome_names.len();
    sf.temps = vec![0.5f32; nb];
    sf.frozen = vec![false; nb];
    let zoom = crussty_chunkgen::sha256::obfuscate_seed(seed);
    let sections = (height as usize) / 16;
    let need = sections * 64;
    let chunks: Vec<(i32, i32)> = (0..8)
        .flat_map(|dz| (0..8).map(move |dx| (3000 + dx, 3000 + dz)))
        .collect();

    // terrain seed buffers per chunk (filled once)
    let mut terrains: Vec<[u16; crussty_chunkgen::nochunk::OUT_LEN]> = Vec::with_capacity(chunks.len());
    let mut hoods = Vec::with_capacity(chunks.len());
    let mut marks = Vec::new();
    let mut tmp = [0u16; crussty_chunkgen::nochunk::OUT_LEN];
    for &(cx, cz) in &chunks {
        g.fill_chunk(cx, cz, &[0, 0], &mut tmp, &mut marks);
        marks.clear();
        terrains.push(tmp);
        let mut center = vec![0i32; need];
        crussty_chunkgen::biome263::fill_biomes263(&biomes, min_y, height, cx, cz, &mut center);
        let hood = crussty_chunkgen::ffi::hood263_pub(
            Some(&biomes),
            min_y,
            height,
            cx,
            cz,
            Some(center.into_boxed_slice()),
        )
        .expect("hood");
        hoods.push(hood);
    }

    // parity sanity inside the bench: buffers must be identical (legs share
    // this process; a mismatch invalidates the timing comparison).
    // BANDAB=1 switches the A/B to the cont-174 aux band clip: the timed legs
    // alternate band_ov Some(true)/Some(false) (fast follows the env), and the
    // parity assert compares the band legs.
    let bandab = std::env::var("BANDAB").ok().map(|v| v != "0").unwrap_or(false);
    {
        let mut a = terrains[0];
        let mut b = terrains[0];
        let mut mf = Vec::new();
        let mut ms = Vec::new();
        if bandab {
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, chunks[0].0, chunks[0].1, &mut a, &mut mf, &hoods[0], zoom,
                None, Some(true),
            );
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, chunks[0].0, chunks[0].1, &mut b, &mut ms, &hoods[0], zoom,
                None, Some(false),
            );
        } else {
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, chunks[0].0, chunks[0].1, &mut a, &mut mf, &hoods[0], zoom,
                Some(true), None,
            );
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, chunks[0].0, chunks[0].1, &mut b, &mut ms, &hoods[0], zoom,
                Some(false), None,
            );
        }
        assert_eq!(a, b, "leg divergence — timings void");
        assert_eq!(mf, ms, "mark divergence — timings void");
        println!(
            "parity: chunk 0 legs bit-exact ({} mode, marks {})",
            if bandab { "band A/B" } else { "fast/slow A/B" },
            mf.len()
        );
    }

    // warmup both legs once (page faults, caches)
    for (i, &(cx, cz)) in chunks.iter().enumerate() {
        let mut o = terrains[i];
        let mut mk = Vec::new();
        crussty_chunkgen::surface263::apply_surface263_mode(
            &sf, min_y, height, sea, cx, cz, &mut o, &mut mk, &hoods[i], zoom, Some(false), None,
        );
        crussty_chunkgen::surface263::apply_surface263_mode(
            &sf, min_y, height, sea, cx, cz, &mut o, &mut mk, &hoods[i], zoom, Some(true), None,
        );
        if bandab {
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, cx, cz, &mut o, &mut mk, &hoods[i], zoom, None, Some(false),
            );
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, cx, cz, &mut o, &mut mk, &hoods[i], zoom, None, Some(true),
            );
        }
    }

    let mut fast_us: Vec<f64> = Vec::new();
    let mut slow_us: Vec<f64> = Vec::new();
    // arm the lib's stage timers (standalone bins: the JNI prof lane is not
    // here to flip the static); PROF=0 keeps the counters off (prod config)
    let prof_on = std::env::var("PROF").ok().map(|v| v != "0").unwrap_or(true);
    crussty_chunkgen::df263::PROF_ON_263.store(prof_on, std::sync::atomic::Ordering::Relaxed);
    let mut fast_walk_us: Vec<f64> = Vec::new();
    let mut slow_walk_us: Vec<f64> = Vec::new();
    let mut fast_aux_us: Vec<f64> = Vec::new();
    let mut slow_aux_us: Vec<f64> = Vec::new();
    let rd = |a: &std::sync::atomic::AtomicU64| a.load(std::sync::atomic::Ordering::Relaxed);
    for it in 0..iters {
        // alternate leg order per iteration to cancel thermal drift
        let slow_first = it % 2 == 0;
        for (i, &(cx, cz)) in chunks.iter().enumerate() {
            let mut o = terrains[i];
            let mut mk = Vec::new();
            let (first, second) = if slow_first { (false, true) } else { (true, false) };
            let (w0, a0) = (
                rd(&crussty_chunkgen::df263::PROF_STAGE_SURF_WALK),
                rd(&crussty_chunkgen::df263::PROF_STAGE_SURF_AUX),
            );
            let t0 = std::time::Instant::now();
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, cx, cz, &mut o, &mut mk, &hoods[i], zoom,
                if bandab { None } else { Some(first) },
                if bandab { Some(first) } else { None },
            );
            let d_first = t0.elapsed().as_secs_f64() * 1e6;
            let (w1, a1) = (
                rd(&crussty_chunkgen::df263::PROF_STAGE_SURF_WALK),
                rd(&crussty_chunkgen::df263::PROF_STAGE_SURF_AUX),
            );
            let mut o2 = terrains[i];
            let mut mk2 = Vec::new();
            let t1 = std::time::Instant::now();
            crussty_chunkgen::surface263::apply_surface263_mode(
                &sf, min_y, height, sea, cx, cz, &mut o2, &mut mk2, &hoods[i], zoom,
                if bandab { None } else { Some(second) },
                if bandab { Some(second) } else { None },
            );
            let d_second = t1.elapsed().as_secs_f64() * 1e6;
            let (w2, a2) = (
                rd(&crussty_chunkgen::df263::PROF_STAGE_SURF_WALK),
                rd(&crussty_chunkgen::df263::PROF_STAGE_SURF_AUX),
            );
            let (f, s) = if first { (d_first, d_second) } else { (d_second, d_first) };
            let (fw, sw) = if first {
                ((w1 - w0) as f64 / 1e3, (w2 - w1) as f64 / 1e3)
            } else {
                ((w2 - w1) as f64 / 1e3, (w1 - w0) as f64 / 1e3)
            };
            let (fa, sa) = if first {
                ((a1 - a0) as f64 / 1e3, (a2 - a1) as f64 / 1e3)
            } else {
                ((a2 - a1) as f64 / 1e3, (a1 - a0) as f64 / 1e3)
            };
            fast_us.push(f);
            slow_us.push(s);
            if prof_on {
                fast_walk_us.push(fw);
                slow_walk_us.push(sw);
                fast_aux_us.push(fa);
                slow_aux_us.push(sa);
            }
        }
    }
    let med = |mut v: Vec<f64>| -> f64 {
        v.sort_by(|a, b| a.partial_cmp(b).unwrap());
        v[v.len() / 2]
    };
    let (fm, sm) = (med(fast_us), med(slow_us));
    println!(
        "surface263 tail per-chunk median: FAST={:.1}us SLOW={:.1}us  delta={:+.1}us ({:+.1}%)  n={} legs x {} iters",
        fm,
        sm,
        fm - sm,
        (fm - sm) / sm * 100.0,
        chunks.len(),
        iters
    );
    if prof_on && !fast_walk_us.is_empty() {
        let fw_m = med(std::mem::take(&mut fast_walk_us));
        let sw_m = med(std::mem::take(&mut slow_walk_us));
        let fa_m = med(std::mem::take(&mut fast_aux_us));
        let sa_m = med(std::mem::take(&mut slow_aux_us));
        println!(
            "stage split (prof): walk FAST={:.1}us SLOW={:.1}us ({:+.1}%) | aux FAST={:.1}us SLOW={:.1}us",
            fw_m,
            sw_m,
            (fw_m - sw_m) / sw_m * 100.0,
            fa_m,
            sa_m
        );
    }
}
