// matgap — material-gap diagnostic for the c-saves bridge path.
//
// Answers three questions empirically (no code reading, no guessing):
// 1. What id vocabulary does the embedded-vanilla C-ABI fill actually emit?
//    (c-saves regen.rs panics on ids >= 22 — "outside the frozen registry")
// 2. Is the surface stage alive on the bridge path (grass/dirt present) or
//    dead (surface writes AIR via the unwrap_or(0) fallback)?
// 3. What do the 36 surface states map to (the ids table the JVM normally
//    assigns — who assigns it on the embedded path)?
use crussty_chunkgen::ffi;

fn dump_chunk(id: i64, cx: i32, cz: i32, label: &str, states: &[String], nstates: usize) {
    let mut out = [0u16; 98304];
    ffi::fill(id, cx, cz, &mut out);
    let mut hist = std::collections::BTreeMap::<u16, usize>::new();
    for &v in out.iter() {
        *hist.entry(v).or_insert(0) += 1;
    }
    let max_id = *hist.keys().max().unwrap_or(&0);
    let over22: Vec<(u16, usize)> = hist.iter().filter(|(k, _)| **k >= 22).map(|(k, v)| (*k, *v)).collect();
    println!("--- chunk ({cx},{cz}) [{label}] max_id={max_id} distinct={} over22={}", hist.len(), over22.len());
    for (k, v) in hist.iter() {
        let name = if (*k as usize) < states.len() {
            states[*k as usize].as_str()
        } else if *k < 22 {
            "<base-no-state-entry>"
        } else {
            "<UNMAPPED>"
        };
        println!("  id {k:>3} x{v:<7} {name}");
        if *v < 40 && *k < 22 {
            // rare base ids still interesting, print; nothing else
        }
    }
    let _ = nstates;
}

fn main() {
    let seed: i64 = 3257840388504953787; // the campaign baseline seed
    let id = ffi::ctx_new_bridge(seed, -64, 384, 63);
    assert!(id > 0, "ctx_new failed");
    let states = ffi::surface_states_of(id).unwrap_or_default();
    println!("surface states table ({}):", states.len());
    for (i, s) in states.iter().enumerate() {
        println!("  state[{i}] = {s}");
    }
    println!("biome names = {}", ffi::ctx_biome_names_of(id).map(|v| v.len()).unwrap_or(0));
    // diverse terrain: ocean, plains, big mountains (like JJThunder peaks), frozen ocean, badlands
    dump_chunk(id, 0, 0, "spawn", &states, states.len());
    dump_chunk(id, 140, -96, "mountains?", &states, states.len());
    dump_chunk(id, -500, 800, "far range A", &states, states.len());
    dump_chunk(id, 2000, 2000, "far range B", &states, states.len());
    dump_chunk(id, -1400, 300, "far range C", &states, states.len());
}
