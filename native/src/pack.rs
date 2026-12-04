//! cont-170: CHUNK MATERIALIZATION PACK — the Java layoutBulk section
//! scans/packing + rebuildHeightmaps column scans, relocated to Rust.
//!
//! Parity contract: this is a LITERAL port of CrusstyChunkGenerator
//! layoutBulk (paths var28=1 singleton-air / 2 linear / 3 global / 4
//! fallback) + rebuildHeightmaps (fused <=8-types branch), driven by the
//! SAME tables Java uses (globalIdById, matTicking, matFluidTicking,
//! matSpecial, sectionStatesById-known, per-heightmap-type opaque masks).
//! Every output bit matches what Java produced before; only the CPU cost
//! moved off the Java heap. Unknown ids (sectionStatesById[id] == null)
//! follow the exact Java edge cases:
//!   - global path: mapped to airGlobalId, not counted;
//!   - linear path: slot 0 (air), not counted;
//!   - singleton path: ZeroBit over airState (first short == 0) or
//!     mode-4 fallback when the first short is an unknown non-zero.
//!
//! Wire protocol (all scratch arrays owned by Java, one JNI round trip per
//! chunk):
//!   secMeta  int[24*4]   [mode, palCount, wordCount, tickLen] per section
//!   words    long[]      packed bit storage words, sections sequential
//!                        (each section's range zeroed by Rust first —
//!                        Java's fresh long[] per section semantics)
//!   palIds   int[24*16]  first-encounter-order known non-air ids (linear)
//!   counters int[24*4]   [nonAir, ticking, tickingFluid, special]
//!   tickPos  short[]     concatenated ticking positions (section-local
//!                        index, ascending) — feeds mTickingAdd exactly
//!                        like the Java loop it replaces
//!   tickOff  int[24]     start offset of each section's run in tickPos
//!   hmapWords long[n*36] 9-bit 256-entry raw heightmap words per type,
//!                        n = Java heightmap map size (<= 8; -2 otherwise)
//! Returns: 0 = packed (Java assembles via reflection only), -2 = pack
//! overflow / tables missing (Java runs the legacy layout for the chunk).

use std::sync::atomic::{AtomicBool, Ordering};

use crate::nochunk::OUT_LEN;

pub const SECTIONS: usize = OUT_LEN / 4096; // 24
pub const HMAP_WORDS: usize = 36; // 9 bits * 256 entries

/// Per-call table snapshot passed down by Java on EVERY pack call (the
/// extendPalette lazy id-space extension can replace the backing arrays
/// mid-session; a per-call snapshot is always consistent with the chunk
/// being packed and immune to the layoutBulk stale-length race that made
/// bulkBroken permanent on AIOOBE). All indexed by the shared short id
/// space of the fill buffer.
pub struct PackTablesView<'a> {
    /// globalIdById[id] — global MC state id (packed into global-path words)
    pub global_id: &'a [i32],
    pub air_global: i32,
    /// vanilla PalettedContainer configuration bits for the global path
    pub global_bits: i32,
    pub ticking: &'a [u8],
    pub fluid_ticking: &'a [u8],
    pub special: &'a [u8],
    /// sectionStatesById[id] != null
    pub known: &'a [u8],
}

/// Rust-side timing of the pack pass (surfaced via profStatsGlobal).
pub static PACK_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
pub static PACK_CHUNKS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
pub static PACK_FAIL: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

/// The pack pass over a COMPLETED fill buffer. Bit-exact port of the Java
/// layoutBulk section logic + rebuildHeightmaps fused scan.
#[allow(clippy::too_many_arguments)]
pub fn pack_from_out(
    out: &[u16; OUT_LEN],
    t: &PackTablesView<'_>,
    opaque: Option<&[u8]>,
    hmap_words: &mut [i64],
    sec_meta: &mut [i32],
    words: &mut [i64],
    pal_ids: &mut [i32],
    counters: &mut [i32],
    tick_pos: &mut [i16],
    tick_off: &mut [i32],
) -> i32 {
    let t0 = std::time::Instant::now();
    let id_space = t.known.len().min(65536);
    if id_space < 16 {
        PACK_FAIL.fetch_add(1, Ordering::Relaxed);
        PACK_NS.fetch_add(t0.elapsed().as_nanos() as u64, Ordering::Relaxed);
        return -2;
    }

    // Heightmap lane: fused <=8-type port; n derived from the words buffer.
    if let Some(op) = opaque {
        if hmap_words.len() >= HMAP_WORDS {
            let n = (hmap_words.len() / HMAP_WORDS).min(8);
            if n > 0 {
                pack_heightmaps(out, op, n, hmap_words);
            }
        }
    }

    let global_words = if t.global_bits > 0 && t.global_bits < 64 {
        let per = 64 / t.global_bits as usize;
        (4096 + per - 1) / per
    } else {
        64
    };
    let mut word_w = 0usize; // sequential write cursor into words[]
    let mut tick_w = 0usize; // sequential write cursor into tick_pos[]
    let mut ok = true;
    let mut slot_tbl = vec![0u16; id_space];

    for s in 0..SECTIONS {
        let base = s * 4096;
        let sec = &out[base..base + 4096];
        let sm = &mut sec_meta[s * 4..s * 4 + 4];
        let cnt = &mut counters[s * 4..s * 4 + 4];
        tick_off[s] = tick_w as i32;

        // first-encounter distinct known non-air collection (Java var34 scan)
        let mut pal: [u16; 16] = [0; 16];
        let mut pal_n = 1usize; // slot 0 reserved for air (Java var59 semantics)
        let mut overflow = false;
        'scan: for &id in sec.iter() {
            let idx = id as usize;
            if idx < id_space && t.known[idx] != 0 && slot_tbl[idx] == 0 {
                if pal_n >= 16 {
                    overflow = true;
                    break 'scan;
                }
                pal[pal_n] = id;
                slot_tbl[idx] = pal_n as u16;
                pal_n += 1;
            }
        }
        let first = sec[0];

        if overflow {
            // global path (Java var28 = 3)
            let bits = t.global_bits as usize;
            if bits == 0 || bits >= 64 || word_w + global_words > words.len() {
                PACK_FAIL.fetch_add(1, Ordering::Relaxed);
                ok = false;
                break;
            }
            let per = 64 / bits;
            let mask = (1i64 << bits) - 1;
            for w in words[word_w..word_w + global_words].iter_mut() {
                *w = 0;
            }
            let mut na = 0i32;
            let mut ti = 0i32;
            let mut fl = 0i32;
            let mut sp = 0i32;
            for (i, &id) in sec.iter().enumerate() {
                let idx = id as usize;
                let val: i64 = if idx < id_space && t.known[idx] != 0 {
                    na += 1;
                    if t.ticking.get(idx).copied().unwrap_or(0) != 0 {
                        ti += 1;
                    }
                    if t.fluid_ticking.get(idx).copied().unwrap_or(0) != 0 {
                        fl += 1;
                    }
                    if t.special.get(idx).copied().unwrap_or(0) != 0 {
                        sp += 1;
                    }
                    t.global_id[idx] as i64
                } else {
                    t.air_global as i64
                };
                words[word_w + i / per] |= (val & mask) << ((i % per) * bits);
            }
            word_w += global_words;
            sm[0] = 3;
            sm[1] = 0;
            sm[2] = global_words as i32;
            cnt[0] = na;
            cnt[1] = ti;
            cnt[2] = fl;
            cnt[3] = sp;
        } else if pal_n == 1 {
            // singleton path (Java var28 = 1 when first is air/unknown-null;
            // mode 4 when first is an unknown non-zero — Java var76 == null)
            if first != 0 {
                let idx = first as usize;
                if idx >= id_space || t.known[idx] == 0 {
                    sm[0] = 4;
                    sm[1] = 0;
                    sm[2] = 0;
                    cnt[0] = 0;
                    cnt[1] = 0;
                    cnt[2] = 0;
                    cnt[3] = 0;
                    continue;
                }
                // first is KNOWN non-air but the scan collected nothing —
                // unreachable in Java too (defensive mode 4, catch-branch
                // semantics)
                sm[0] = 4;
                sm[1] = 0;
                sm[2] = 0;
                cnt[0] = 0;
                cnt[1] = 0;
                cnt[2] = 0;
                cnt[3] = 0;
                continue;
            }
            sm[0] = 0;
            sm[1] = 0;
            sm[2] = 0;
            cnt[0] = 0;
            cnt[1] = 0;
            cnt[2] = 0;
            cnt[3] = 0;
        } else {
            // linear path (Java var28 = 2): 4-bit slots, air first
            if word_w + 256 > words.len() {
                PACK_FAIL.fetch_add(1, Ordering::Relaxed);
                ok = false;
                break;
            }
            for w in words[word_w..word_w + 256].iter_mut() {
                *w = 0;
            }
            let mut na = 0i32;
            let mut ti = 0i32;
            let mut fl = 0i32;
            let mut sp = 0i32;
            for (i, &id) in sec.iter().enumerate() {
                let idx = id as usize;
                let slot: u16 = if idx < id_space && t.known[idx] != 0 {
                    slot_tbl[idx]
                } else {
                    0
                };
                if slot != 0 {
                    na += 1;
                    if t.ticking.get(idx).copied().unwrap_or(0) != 0 {
                        ti += 1;
                    }
                    if t.fluid_ticking.get(idx).copied().unwrap_or(0) != 0 {
                        fl += 1;
                    }
                    if t.special.get(idx).copied().unwrap_or(0) != 0 {
                        sp += 1;
                    }
                }
                words[word_w + (i >> 4)] |= (slot as i64) << ((i & 15) << 2);
            }
            // palette ids (Java rebuilds List [airState, ...] from these)
            let pi = &mut pal_ids[s * 16..s * 16 + pal_n - 1];
            for (j, p) in pi.iter_mut().enumerate() {
                *p = pal[j + 1] as i32;
            }
            word_w += 256;
            sm[0] = 2;
            sm[1] = (pal_n - 1) as i32;
            sm[2] = 256;
            cnt[0] = na;
            cnt[1] = ti;
            cnt[2] = fl;
            cnt[3] = sp;
        }

        // ticking positions (Java mTickingAdd loop, section-local index;
        // raw id != 0 gate exactly like the Java condition)
        if cnt[1] > 0 {
            if tick_w + cnt[1] as usize > tick_pos.len() {
                PACK_FAIL.fetch_add(1, Ordering::Relaxed);
                ok = false;
                break;
            }
            for (i, &id) in sec.iter().enumerate() {
                let idx = id as usize;
                if id != 0 && t.ticking.get(idx).copied().unwrap_or(0) != 0 {
                    tick_pos[tick_w] = i as i16;
                    tick_w += 1;
                }
            }
            sm[3] = cnt[1];
        } else {
            sm[3] = 0;
        }

        // release the slot table entries used by this section
        for p in &pal[1..pal_n] {
            slot_tbl[*p as usize] = 0;
        }
    }

    if !ok {
        PACK_NS.fetch_add(t0.elapsed().as_nanos() as u64, Ordering::Relaxed);
        return -2;
    }
    PACK_CHUNKS.fetch_add(1, Ordering::Relaxed);
    PACK_NS.fetch_add(t0.elapsed().as_nanos() as u64, Ordering::Relaxed);
    0
}

/// rebuildHeightmaps fused <=8-types branch: per column top-down scan of
/// out[] (relative-y-major, same layout the Java loop reads), heights =
/// relative y + 1, 9-bit packed into per-type words. Literal port of the
/// Java math (var44/var47/var49/var20 shift-split writes included).
fn pack_heightmaps(out: &[u16; OUT_LEN], opaque: &[u8], n: usize, hmap_words: &mut [i64]) {
    for w in hmap_words[..n * HMAP_WORDS].iter_mut() {
        *w = 0;
    }
    let mask_all = if n == 8 {
        0xFFu32
    } else {
        (1u32 << n) - 1
    };
    let mut heights = [0i32; 8];
    for x in 0..16usize {
        for z in 0..16usize {
            let col = (z << 4) + x; // out[] column index (Java var38)
            let mut done = 0u32;
            let mut left = n;
            heights = [0i32; 8];
            let mut y: i32 = 383;
            while y >= 0 && left > 0 {
                let id = out[((y as usize) << 8) + col] as usize;
                if id != 0 {
                    let mut bits = (opaque.get(id).copied().unwrap_or(0) as u32) & !done & mask_all;
                    while bits != 0 {
                        let t = bits.trailing_zeros() as usize;
                        bits &= bits - 1;
                        heights[t] = y + 1;
                        done |= 1 << t;
                        left -= 1;
                    }
                }
                y -= 1;
            }
            // 9-bit pack (Java var44 = x*16+z column index in the heightmap)
            let hm_col = x * 16 + z;
            let bit = (hm_col * 9) as u32;
            let wi = (bit >> 6) as usize;
            let sh = bit & 63;
            for t in 0..n {
                let v = heights[t] as i64;
                let w = &mut hmap_words[t * HMAP_WORDS..(t + 1) * HMAP_WORDS];
                w[wi] |= v << sh;
                if sh + 9 > 64 {
                    w[wi + 1] |= ((v as u64) >> (64 - sh)) as i64;
                }
            }
        }
    }
}
