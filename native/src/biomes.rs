// Native biome resolution for world-datapack multi_noise biome sources.
//
// Bit-exact port of vanilla 1.21.8 Climate.RTree / ParameterList /
// MultiNoiseBiomeSource semantics (Mojang mappings), including:
// - quantizeCoord: (long)(f32_value * 10000.0f32) — f32 multiply, truncation
//   toward zero (Java (long) cast semantics; NaN -> 0);
// - the RTree build: greedy per-dimension bucketization minimizing the sum
//   of subtree span costs, stable sorts over i64 midpoints (wrapping adds,
//   truncating division), CHILDREN_PER_NODE = 6;
// - the search: strict-< descent with the ThreadLocal warm-start leaf
//   (vanilla lastResult) — the query ORDER is part of the semantics, so
//   fill_biomes walks quarts in the exact vanilla fillBiomesFromNoise order
//   (sections ascending, then x, y, z within a section) and keeps the
//   warm-start in a per-thread cell;
// - climate sampling: the RAW router density functions (temperature,
//   vegetation, continents, erosion, depth, ridges) evaluated at the quart's
//   block coordinates in Direct mode (vanilla Sampler uses
//   RandomState.router() unwrapped functions + SinglePointContext; the
//   f64 -> f32 cast happens BEFORE quantizeCoord).

use crate::density::{InterpState, Mode, Pt};
use crate::worldgen::Assets;
use std::cell::Cell;

pub const N_PARAMS: usize = 7;
/// The depth climate parameter — the only y-variant field of the 26.3
/// overworld climate tuple; the column-folded search (find_value_fold)
/// hoists the other six per quart column.
pub(crate) const DEPTH_IDX: usize = 4;

#[inline]
fn quantize(v: f64) -> i64 {
    let f = v as f32;
    let q = f * 10000.0f32;
    if q.is_nan() {
        0
    } else {
        q as i64
    }
}

/// [min, max] climate parameter range in quantized long space.
#[derive(Clone, Copy, Debug)]
pub struct Param {
    pub min: i64,
    pub max: i64,
}

impl Param {
    #[inline]
    pub fn distance(&self, v: i64) -> i64 {
        let up = v.wrapping_sub(self.max);
        let down = self.min.wrapping_sub(v);
        if up > 0 {
            up
        } else {
            down.max(0)
        }
    }

    #[inline]
    fn span(&self, other: Option<Param>) -> Param {
        match other {
            None => *self,
            Some(o) => Param {
                min: self.min.min(o.min),
                max: self.max.max(o.max),
            },
        }
    }
}

#[derive(Clone)]
pub struct BiomeEntry {
    /// Stable index into the ctx-level biome name table (Java resolves the
    /// names to registry ids once at boot).
    pub biome_idx: u32,
    pub params: [Param; N_PARAMS], // T, H, C, E, D, W, offset-range
}

// ---------------------------------------------------------------------------
// RTree
// ---------------------------------------------------------------------------

const CHILDREN_PER_NODE: usize = 6;

#[derive(Clone)]
enum Node {
    Leaf(usize),
    SubTree {
        space: Box<[Param; N_PARAMS]>,
        children: Vec<Node>,
    },
}

#[inline]
fn mid_of(p: &Param, absolute: bool) -> i64 {
    // Java: (parameter.min() + parameter.max()) / 2L — wrapping add, Java
    // long division truncates toward zero like Rust i64 /, Math.abs wraps.
    let m = p.min.wrapping_add(p.max) / 2;
    if absolute {
        m.wrapping_abs()
    } else {
        m
    }
}

fn node_space<'a>(node: &'a Node, entries: &'a [BiomeEntry]) -> &'a [Param; N_PARAMS] {
    match node {
        Node::Leaf(i) => &entries[*i].params,
        Node::SubTree { space, .. } => space,
    }
}

/// cont-206 A5-final: preorder flatten of the RTree into the arena used by
/// the column-folded search (search_arena_col). Direct children live in the
/// flat children_index array (per-node [ch0, ch1) slices); leaves record the
/// entry's arena slot in leaf_arena.
fn flatten_arena(
    root: &Node,
    entries: &[BiomeEntry],
) -> (Vec<ArenaNode263>, Vec<u32>, Vec<u32>, Vec<i64>) {
    let mut arena: Vec<ArenaNode263> = Vec::new();
    let mut children_index: Vec<u32> = Vec::new();
    let mut leaf_arena: Vec<u32> = vec![0; entries.len()];
    let mut space_soa: Vec<i64> = Vec::new();
    fn rec(
        node: &Node,
        entries: &[BiomeEntry],
        arena: &mut Vec<ArenaNode263>,
        children_index: &mut Vec<u32>,
        leaf_arena: &mut [u32],
        space_soa: &mut Vec<i64>,
    ) -> u32 {
        match node {
            Node::Leaf(i) => {
                let idx = arena.len() as u32;
                arena.push(ArenaNode263 {
                    leaf: *i as i32,
                    space: Box::new(entries[*i].params),
                    ch0: 0,
                    ch1: 0,
                    soa_off: 0,
                });
                leaf_arena[*i] = idx;
                idx
            }
            Node::SubTree { space, children } => {
                let idx = arena.len() as u32;
                arena.push(ArenaNode263 {
                    leaf: -1,
                    space: space.clone(),
                    ch0: 0,
                    ch1: 0,
                    soa_off: 0,
                });
                // RESERVE this node's direct-child slice BEFORE recursing —
                // each recursive call reserves and fills ITS OWN slice, so
                // the parent's slice must be carved out first.
                let ch0 = children_index.len() as u32;
                children_index.resize(ch0 as usize + children.len(), 0);
                // cont-206b A5-next: the SoA SIMD block for this node's
                // children spaces (chunks of 8 lanes, 14 vectors per chunk,
                // zero-padded tail).
                let k = children.len();
                let chunks = k.div_ceil(8);
                let soa_off = space_soa.len() as u32;
                space_soa.resize(soa_off as usize + chunks * 14 * 8, 0);
                for (j, ch) in children.iter().enumerate() {
                    let child_idx = rec(ch, entries, arena, children_index, leaf_arena, space_soa);
                    children_index[ch0 as usize + j] = child_idx;
                    let sp: &[Param; N_PARAMS] = match ch {
                        Node::Leaf(i) => &entries[*i].params,
                        Node::SubTree { space, .. } => space,
                    };
                    let c = j / 8;
                    let lane = j % 8;
                    for d in 0..N_PARAMS {
                        space_soa[soa_off as usize + c * 112 + d * 16 + lane] = sp[d].min;
                        space_soa[soa_off as usize + c * 112 + d * 16 + 8 + lane] = sp[d].max;
                    }
                }
                let a = &mut arena[idx as usize];
                a.ch0 = ch0;
                a.ch1 = ch0 + k as u32;
                a.soa_off = soa_off;
                idx
            }
        }
    }
    rec(
        root,
        entries,
        &mut arena,
        &mut children_index,
        &mut leaf_arena,
        &mut space_soa,
    );
    (arena, children_index, leaf_arena, space_soa)
}

#[inline]
fn dist_sum(space: &[Param; N_PARAMS], values: &[i64; N_PARAMS]) -> i64 {
    let mut l: i64 = 0;
    for i in 0..N_PARAMS {
        let d = space[i].distance(values[i]);
        l = l.wrapping_add(d.wrapping_mul(d));
    }
    l
}

/// Java List.sort over a thenComparing chain of per-dim midpoint keys.
fn sort_nodes(children: &mut [Node], entries: &[BiomeEntry], dim0: usize, absolute: bool) {
    children.sort_by(|a, b| {
        for i in 0..N_PARAMS {
            let d = (dim0 + i) % N_PARAMS;
            let ka = mid_of(&node_space(a, entries)[d], absolute);
            let kb = mid_of(&node_space(b, entries)[d], absolute);
            if ka != kb {
                return ka.cmp(&kb);
            }
        }
        std::cmp::Ordering::Equal
    });
}

fn bucketize(nodes: &[Node]) -> Vec<Vec<Node>> {
    bucketize_cpn(nodes, CHILDREN_PER_NODE)
}

/// Java bucketize with the variable children-per-node base:
/// expectedChildrenCount = (int)Math.pow(cpn, floor(log(n - 0.01) / log(cpn))).
fn bucketize_cpn(nodes: &[Node], cpn: usize) -> Vec<Vec<Node>> {
    let n = nodes.len();
    let base = cpn as f64;
    let bucket = if n == 0 {
        1
    } else {
        let b = base.powf(((n as f64 - 0.01).ln() / base.ln()).floor());
        let b = b as usize;
        if b == 0 {
            1
        } else {
            b
        }
    };
    let mut out = Vec::new();
    let mut cur = Vec::new();
    for node in nodes {
        cur.push(node.clone());
        if cur.len() >= bucket {
            out.push(std::mem::take(&mut cur));
        }
    }
    if !cur.is_empty() {
        out.push(cur);
    }
    out
}

fn subtree_space(children: &[Node], entries: &[BiomeEntry]) -> Box<[Param; N_PARAMS]> {
    let mut space: [Option<Param>; N_PARAMS] = Default::default();
    for node in children {
        let s = node_space(node, entries);
        for d in 0..N_PARAMS {
            space[d] = Some(s[d].span(space[d]));
        }
    }
    Box::new(std::array::from_fn(|d| space[d].unwrap()))
}

fn build(mut children: Vec<Node>, entries: &[BiomeEntry]) -> Node {
    build_cpn(children, entries, CHILDREN_PER_NODE)
}

/// Vanilla RTree.build with a variable children-per-node: 1.21.8 (moonrise
/// ChunkGenRTree era) used 6; 26.3 moved the tree back into Climate.RTree
/// with CHILDREN_PER_NODE = 19 (decompiled from paper-26.3-222).
fn build_cpn(mut children: Vec<Node>, entries: &[BiomeEntry], cpn: usize) -> Node {
    if children.is_empty() {
        panic!("biome RTree: no children");
    }
    if children.len() == 1 {
        return children.pop().unwrap();
    }
    if children.len() <= cpn {
        // Java: sort by sum over dims of Math.abs(mid) (wrapping)
        children.sort_by_key(|node| {
            let s = node_space(node, entries);
            let mut l: i64 = 0;
            for d in 0..N_PARAMS {
                l = l.wrapping_add(mid_of(&s[d], true));
            }
            l
        });
        let space = subtree_space(&children, entries);
        return Node::SubTree {
            space,
            children,
        };
    }
    let mut best_cost = i64::MAX;
    let mut best_dim = 0usize;
    let mut best_buckets: Vec<Vec<Node>> = Vec::new();
    for dim in 0..N_PARAMS {
        let mut ch = children.clone();
        sort_nodes(&mut ch, entries, dim, false);
        let buckets = bucketize_cpn(&ch, cpn);
        let mut cost: i64 = 0;
        for b in &buckets {
            let space = subtree_space(b, entries);
            for d in 0..N_PARAMS {
                cost = cost.wrapping_add(space[d].max.wrapping_sub(space[d].min).wrapping_abs());
            }
        }
        if best_cost > cost {
            best_cost = cost;
            best_dim = dim;
            best_buckets = buckets;
        }
    }
    // Java: sort(minBuckets, paramSpaceSize, minDimension, true) — the full
    // thenComparing chain over (minDimension + d) % dims of |mid| (decompile
    // 26.3: sort() builds comparator(dim) thenComparing for d in 1..dims;
    // the same comparator applies to SubTrees via their spanned space).
    let mut subs: Vec<(Box<[Param; N_PARAMS]>, Vec<Node>)> = best_buckets
        .into_iter()
        .map(|b| {
            let space = subtree_space(&b, entries);
            (space, b)
        })
        .collect();
    subs.sort_by(|(sa, _), (sb, _)| {
        for i in 0..N_PARAMS {
            let d = (best_dim + i) % N_PARAMS;
            let ka = mid_of(&sa[d], true);
            let kb = mid_of(&sb[d], true);
            if ka != kb {
                return ka.cmp(&kb);
            }
        }
        std::cmp::Ordering::Equal
    });
    let children: Vec<Node> = subs
        .into_iter()
        .map(|(_, b)| build_cpn(b, entries, cpn))
        .collect();
    let space = subtree_space(&children, entries);
    Node::SubTree {
        space,
        children,
    }
}

// ---------------------------------------------------------------------------
// Compiled biome source
// ---------------------------------------------------------------------------

pub struct BiomeSourceData {
    /// Deduplicated biome names (stable order = first appearance).
    pub biome_names: Vec<String>,
    pub entries: Vec<BiomeEntry>,
    root: Node,
    /// cont-206 A5-final: flattened preorder arena of the RTree for the
    /// column-folded fill walk (search_arena_col). Bit-exact mirror of
    /// search(): integer (i64 wrapping) arithmetic is associative, so the
    /// dist_sum split cdist[node] + d4*d4 (the 6 column-constant params
    /// hoisted per quart column) reproduces the full 7-term sum exactly.
    arena: Vec<ArenaNode263>,
    /// Direct-child arena indices (per-node slices via ArenaNode263 ch0/ch1).
    children_index: Vec<u32>,
    /// cont-206b A5-next: SoA children-space blocks for the SIMD dist_sum
    /// (see ArenaNode263::soa_off). Built once at flatten time.
    space_soa: Vec<i64>,
    /// entries.len() indexes → arena node index of the Leaf.
    leaf_arena: Vec<u32>,
}

/// One preorder node of the flattened RTree arena. Direct children are
/// arena indices stored in the flat children_index array; ch0/ch1 delimit
/// this node's slice of it. Subtree nodes additionally point at their
/// children's spaces in the SoA SIMD layout (cont-206b A5-next).
struct ArenaNode263 {
    /// leaf: i32 >= 0 => Leaf(leaf) terminal (search returns it);
    /// < 0 => SubTree with children_index[ch0..ch1] direct children.
    leaf: i32,
    space: Box<[Param; N_PARAMS]>,
    ch0: u32,
    ch1: u32,
    /// offset into BiomeSourceData::space_soa (0 for leaves): this node's
    /// children spaces packed as ceil(k/8) chunks of 14×8 i64 lanes
    /// (d0min,d0max,d1min,...,d6max), 8 lanes per vector, zero-padded.
    soa_off: u32,
}

impl BiomeSourceData {
    /// Parse the winning multi_noise biome source from the pack assets
    /// (dimension/overworld.json -> generator.biome_source).
    pub fn from_assets(assets: &Assets) -> Option<BiomeSourceData> {
        let mut dim_path: Option<&String> = None;
        for p in assets.paths() {
            if p.ends_with("/dimension/overworld.json") {
                dim_path = match dim_path {
                    Some(cur) if cur <= p => Some(cur),
                    _ => Some(p),
                };
            }
        }
        let dp = dim_path?;
        let text = std::str::from_utf8(assets.get(dp)?).ok()?;
        let json = crate::json::parse(text).ok()?;
        let bs = json.get("generator")?.get("biome_source")?;
        let ty = bs.get("type").and_then(crate::json::Json::as_str)?;
        if ty != "minecraft:multi_noise" {
            return None;
        }
        if bs.get("preset").is_some() {
            // vanilla preset lists are not data-driven; unsupported for now
            return None;
        }
        let list = bs.get("biomes")?.as_arr()?;
        let mut names: Vec<String> = Vec::new();
        let mut entries: Vec<BiomeEntry> = Vec::new();
        for el in list {
            let name = el.get("biome").and_then(crate::json::Json::as_str)?;
            let biome_idx = match names.iter().position(|n| n == name) {
                Some(i) => i as u32,
                None => {
                    names.push(name.to_string());
                    (names.len() - 1) as u32
                }
            };
            let p = el.get("parameters")?;
            let get = |key: &str| -> Option<(i64, i64)> {
                let v = p.get(key)?;
                if let Some(arr) = v.as_arr() {
                    if arr.len() != 2 {
                        return None;
                    }
                    let a = arr[0].as_f64()?;
                    let b = arr[1].as_f64()?;
                    Some((quantize(a), quantize(b)))
                } else {
                    let a = v.as_f64()?;
                    let q = quantize(a);
                    Some((q, q))
                }
            };
            let (t, h, c, e, d, w, o) = (
                get("temperature")?,
                get("humidity")?,
                get("continentalness")?,
                get("erosion")?,
                get("depth")?,
                get("weirdness")?,
                get("offset")?,
            );
            entries.push(BiomeEntry {
                biome_idx,
                params: [
                    Param { min: t.0, max: t.1 },
                    Param { min: h.0, max: h.1 },
                    Param { min: c.0, max: c.1 },
                    Param { min: e.0, max: e.1 },
                    Param { min: d.0, max: d.1 },
                    Param { min: w.0, max: w.1 },
                    Param { min: o.0, max: o.1 },
                ],
            });
        }
        if entries.is_empty() {
            return None;
        }
        let leaves: Vec<Node> = (0..entries.len()).map(Node::Leaf).collect();
        let root = build(leaves, &entries);
        let (arena, children_index, leaf_arena, space_soa) = flatten_arena(&root, &entries);
        Some(BiomeSourceData {
            biome_names: names,
            entries,
            root,
            arena,
            children_index,
            space_soa,
            leaf_arena,
        })
    }

    /// Parse the 26.3 vanilla multi_noise preset (runtime-extracted by
    /// scripts/ExtractParams263.java from knownPresets() — the 26.3 list
    /// lives in CODE, not data/). Entries carry PRE-QUANTIZED integer
    /// min/max: used as-is, no float round-trip. Tree built with
    /// CHILDREN_PER_NODE = 19 (26.3 Climate.RTree constant).
    pub fn from_params263(text: &str) -> Option<BiomeSourceData> {
        let json = crate::json::parse(text).ok()?;
        let list = json.get("biomes")?.as_arr()?;
        let mut names: Vec<String> = Vec::new();
        let mut entries: Vec<BiomeEntry> = Vec::new();
        for el in list {
            let name = el.get("biome")?.as_str()?;
            let biome_idx = match names.iter().position(|n| n == name) {
                Some(i) => i as u32,
                None => {
                    names.push(name.to_string());
                    (names.len() - 1) as u32
                }
            };
            let p = el.get("parameters")?;
            let get = |key: &str| -> Option<(i64, i64)> {
                let v = p.get(key)?;
                if let Some(arr) = v.as_arr() {
                    if arr.len() != 2 {
                        return None;
                    }
                    Some((arr[0].as_i64()?, arr[1].as_i64()?))
                } else {
                    let a = v.as_i64()?;
                    Some((a, a))
                }
            };
            let (t, h, c, e, d, w, o) = (
                get("temperature")?,
                get("humidity")?,
                get("continentalness")?,
                get("erosion")?,
                get("depth")?,
                get("weirdness")?,
                get("offset")?,
            );
            entries.push(BiomeEntry {
                biome_idx,
                params: [
                    Param { min: t.0, max: t.1 },
                    Param { min: h.0, max: h.1 },
                    Param { min: c.0, max: c.1 },
                    Param { min: e.0, max: e.1 },
                    Param { min: d.0, max: d.1 },
                    Param { min: w.0, max: w.1 },
                    Param { min: o.0, max: o.1 },
                ],
            });
        }
        if entries.is_empty() {
            return None;
        }
        let leaves: Vec<Node> = (0..entries.len()).map(Node::Leaf).collect();
        let root = build_cpn(leaves, &entries, 19);
        // cont-206 A5-final: flatten the built tree (preorder) for the
        // column-folded fill walk.
        let (arena, children_index, leaf_arena, space_soa) = flatten_arena(&root, &entries);
        Some(BiomeSourceData {
            biome_names: names,
            entries,
            root,
            arena,
            children_index,
            space_soa,
            leaf_arena,
        })
    }

    #[inline]
    fn leaf_distance(&self, leaf: usize, values: &[i64; N_PARAMS]) -> i64 {
        dist_sum(&self.entries[leaf].params, values)
    }

    /// Vanilla RTree.search with the warm-start leaf; returns the leaf index.
    fn search(&self, node: &Node, values: &[i64; N_PARAMS], last: Option<usize>) -> usize {
        match node {
            Node::Leaf(i) => *i,
            Node::SubTree { children, .. } => {
                let mut best_dist = match last {
                    Some(li) => self.leaf_distance(li, values),
                    None => i64::MAX,
                };
                let mut best = last;
                for child in children {
                    let d1 = dist_sum(node_space(child, &self.entries), values);
                    if best_dist > d1 {
                        let leaf2 = self.search(child, values, best);
                        let is_same = matches!(child, Node::Leaf(i) if *i == leaf2);
                        let d2 = if is_same {
                            d1
                        } else {
                            self.leaf_distance(leaf2, values)
                        };
                        if best_dist > d2 {
                            best_dist = d2;
                            best = Some(leaf2);
                        }
                    }
                }
                match best {
                    Some(b) => b,
                    None => match children.first() {
                        Some(Node::Leaf(i)) => *i,
                        Some(_) => self.search(&children[0], values, None),
                        None => 0,
                    },
                }
            }
        }
    }

    /// Vanilla-order warm-start search for one quart.
    /// cont-206b A5-next: routes to the SoA SIMD arena search when enabled
    /// (CRUS_BIO_SIMD, default ON — bit-exact by i64 wrapping associativity,
    /// gated by biosearch_arena_simd_matches_scalar + the goldens); falls
    /// back to the legacy memo bank path (memo default OFF since cont-206 =
    /// the plain scalar search) otherwise.
    #[inline]
    pub fn find_value(&self, values: &[i64; N_PARAMS]) -> usize {
        if simd_route_on() {
            return self.find_value_arena(values);
        }
        self.find_value_bank(SEARCH_MEMO_SHARED_BANK, values)
    }

    /// cont-206b A5-next: the full-7 arena search with the SoA SIMD probe.
    /// SEARCH_LAST semantics identical to the scalar search.
    #[inline]
    pub fn find_value_arena(&self, values: &[i64; N_PARAMS]) -> usize {
        let tree_id = self as *const BiomeSourceData as usize;
        let (_, last) = SEARCH_LAST.get();
        let last = if SEARCH_LAST.get().0 == tree_id { last } else { None };
        let leaf = self.search_arena_full(values, last);
        SEARCH_LAST.set((tree_id, Some(leaf)));
        leaf
    }

    /// cont-205 A5-S (site-split): PLAIN vanilla path — no memo probe, no
    /// memo write, SEARCH_LAST still updated (bit-identical to memo_on()=0).
    /// Serves the bulk quart walk (fill_biomes263) and the surface walk:
    /// every call there is a unique spatial tuple (the climate noise is
    /// smooth but the 1e-4 quantize makes repeats measure-zero), so the
    /// memo machinery (wrapping_* hash 4.1% + closure 2.7% per cont-203-b2)
    /// is pure tax, AND its writes evict the deco JNI queries' entries —
    /// the shared bank now serves ONLY deco-phase queries (the measured
    /// hit population).
    #[inline]
    pub fn find_value_plain(&self, values: &[i64; N_PARAMS]) -> usize {
        let tree_id = self as *const BiomeSourceData as usize;
        let (_, last) = SEARCH_LAST.get();
        let last = if SEARCH_LAST.get().0 == tree_id { last } else { None };
        let leaf = self.search(&self.root, values, last);
        SEARCH_LAST.set((tree_id, Some(leaf)));
        leaf
    }

    /// cont-206 A5-final: per-column folded distance table. cdist[k] =
    /// SUM_{i != DEPTH_IDX} distance(arena[k].space[i], col_v[i])^2 (wrapping)
    /// over ALL arena nodes. Built once per quart column (the 6 non-depth
    /// climate params are column-constant); the per-quart search then pays
    /// ONE distance eval per probe instead of seven.
    #[inline]
    pub fn col_fold_dist(&self, col_v: &[i64; N_PARAMS]) -> Vec<i64> {
        self.arena
            .iter()
            .map(|n| {
                let mut l: i64 = 0;
                for (i, p) in n.space.iter().enumerate() {
                    if i == DEPTH_IDX {
                        continue;
                    }
                    let d = p.distance(col_v[i]);
                    l = l.wrapping_add(d.wrapping_mul(d));
                }
                l
            })
            .collect()
    }

    /// cont-206 A5-final: the column-folded arena search — a bit-exact
    /// mirror of search() where every dist_sum(node, values) is replaced by
    /// cdist[node] + distance(space[DEPTH_IDX], depth)^2 (i64 wrapping
    /// associativity: the split sum is congruent mod 2^64 to the full sum,
    /// every comparison sees identical operands). SEARCH_LAST semantics
    /// identical to find_value_plain (same warm-start chain).
    pub fn find_value_fold(
        &self,
        cdist: &[i64],
        values: &[i64; N_PARAMS],
    ) -> usize {
        let tree_id = self as *const BiomeSourceData as usize;
        let (_, last) = SEARCH_LAST.get();
        let last = if SEARCH_LAST.get().0 == tree_id { last } else { None };
        let leaf = self.search_arena_col(cdist, values[DEPTH_IDX], last);
        SEARCH_LAST.set((tree_id, Some(leaf)));
        leaf
    }

    fn search_arena_col(&self, cdist: &[i64], depth: i64, last: Option<usize>) -> usize {
        // warm-start candidate distance = the leaf's folded sum
        let leaf_dist = |leaf: usize| -> i64 {
            let ai = self.leaf_arena[leaf] as usize;
            let d = self.arena[ai].space[DEPTH_IDX].distance(depth);
            cdist[ai].wrapping_add(d.wrapping_mul(d))
        };
        static FOLD_PROBES: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        static FOLD_RECS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        fn rec(
            me: &BiomeSourceData,
            cdist: &[i64],
            depth: i64,
            idx: usize,
            last: Option<usize>,
            leaf_dist: &impl Fn(usize) -> i64,
            probes: &std::sync::atomic::AtomicU64,
            recs: &std::sync::atomic::AtomicU64,
        ) -> usize {
            recs.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            let a = &me.arena;
            let n = &a[idx];
            if n.leaf >= 0 {
                return n.leaf as usize;
            }
            let mut best_dist = match last {
                Some(li) => leaf_dist(li),
                None => i64::MAX,
            };
            let mut best = last;
            for &ci in me.children_index[n.ch0 as usize..n.ch1 as usize].iter() {
                let child = &a[ci as usize];
                let d4 = child.space[DEPTH_IDX].distance(depth);
                let d1 = cdist[ci as usize].wrapping_add(d4.wrapping_mul(d4));
                probes.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                if best_dist > d1 {
                    let leaf2 = rec(me, cdist, depth, ci as usize, best, leaf_dist, probes, recs);
                    let is_same = child.leaf >= 0 && child.leaf as usize == leaf2;
                    let d2 = if is_same {
                        d1
                    } else {
                        leaf_dist(leaf2)
                    };
                    if best_dist > d2 {
                        best_dist = d2;
                        best = Some(leaf2);
                    }
                }
            }
            match best {
                Some(b) => b,
                None => match me.children_index.get(n.ch0 as usize) {
                    Some(&ci0) => {
                        let first = &a[ci0 as usize];
                        if first.leaf >= 0 {
                            first.leaf as usize
                        } else {
                            rec(me, cdist, depth, ci0 as usize, None, leaf_dist, probes, recs)
                        }
                    }
                    None => 0,
                },
            }
        }
        let p = &FOLD_PROBES;
        let r = &FOLD_RECS;
        let out = rec(self, cdist, depth, 0, last, &leaf_dist, p, r);
        FOLD_PROBE_OUT.store(
            (p.load(std::sync::atomic::Ordering::Relaxed) << 32)
                | (r.load(std::sync::atomic::Ordering::Relaxed) & 0xFFFF_FFFF),
            std::sync::atomic::Ordering::Relaxed,
        );
        p.store(0, std::sync::atomic::Ordering::Relaxed);
        r.store(0, std::sync::atomic::Ordering::Relaxed);
        out
    }

    /// cont-206b A5-next: the full-7 arena search with the SoA SIMD probe.
    /// Mirrors search() exactly; every subtree's child distances come from
    /// the precomputed SoA blocks (8 lanes per _mm512 chunk). Bit-exactness:
    /// per lane the SAME i64 ops as Param::distance + dist_sum — sub (2's
    /// complement), max, mullo (wrapping), add (wrapping) — and i64 wrapping
    /// arithmetic is associative, so the SIMD accumulation order cannot
    /// change a single bit. The prune + recursion order is untouched: the
    /// scalar loop reads the precomputed d1 array in child order.
    fn search_arena_full(&self, values: &[i64; N_PARAMS], last: Option<usize>) -> usize {
        fn rec(
            me: &BiomeSourceData,
            values: &[i64; N_PARAMS],
            idx: usize,
            last: Option<usize>,
            simd: u8,
        ) -> usize {
            let a = &me.arena;
            let n = &a[idx];
            if n.leaf >= 0 {
                return n.leaf as usize;
            }
            let leaf_dist = |leaf: usize| -> i64 {
                dist_sum(&me.entries[leaf].params, values)
            };
            let mut best_dist = match last {
                Some(li) => leaf_dist(li),
                None => i64::MAX,
            };
            let mut best = last;
            let kids = &me.children_index[n.ch0 as usize..n.ch1 as usize];
            let k = kids.len();
            // SIMD probe for k >= 4 (below that the gather overhead loses to
            // the 7-term scalar dist_sum LLVM already vectorizes per child).
            let mut buf = [0i64; 40];
            let use_simd = simd == 2 && k >= 4 && k <= 40;
            if use_simd {
                #[cfg(target_arch = "x86_64")]
                unsafe {
                    crate::biomes::simd_dist_block(
                        &me.space_soa,
                        n.soa_off as usize,
                        k,
                        values,
                        &mut buf,
                    );
                }
            }
            for (j, &ci) in kids.iter().enumerate() {
                let child = &a[ci as usize];
                let d1 = if use_simd {
                    buf[j]
                } else {
                    dist_sum(&child.space, values)
                };
                if best_dist > d1 {
                    let leaf2 = rec(me, values, ci as usize, best, simd);
                    let is_same = child.leaf >= 0 && child.leaf as usize == leaf2;
                    let d2 = if is_same {
                        d1
                    } else {
                        leaf_dist(leaf2)
                    };
                    if best_dist > d2 {
                        best_dist = d2;
                        best = Some(leaf2);
                    }
                }
            }
            match best {
                Some(b) => b,
                None => match kids.first() {
                    Some(&ci0) => {
                        let first = &a[ci0 as usize];
                        if first.leaf >= 0 {
                            first.leaf as usize
                        } else {
                            rec(me, values, ci0 as usize, None, simd)
                        }
                    }
                    None => 0,
                },
            }
        }
        rec(self, values, 0, last, simd_state())
    }

    /// cont-205 A5: per-column banked variant for the 26.3 quart fill walk.
    /// Kept for the A5-P leg verdict; the fill walk now uses find_value_plain
    /// (A5-S supersedes it — see bench/bench_cont206_* legs).
    #[inline]
    pub fn find_value_col(&self, col: usize, values: &[i64; N_PARAMS]) -> usize {
        self.find_value_bank(col & (SEARCH_MEMO_BANKS - 2), values)
    }

    #[inline]
    fn find_value_bank(&self, bank: usize, values: &[i64; N_PARAMS]) -> usize {
        let tree_id = self as *const BiomeSourceData as usize;
        let (_, last) = SEARCH_LAST.get();
        let last = if SEARCH_LAST.get().0 == tree_id { last } else { None };
        if !memo_on() {
            let leaf = self.search(&self.root, values, last);
            SEARCH_LAST.set((tree_id, Some(leaf)));
            return leaf;
        }
        let idx = memo_slot_idx(tree_id, values);
        SEARCH_MEMO.with(|m| {
            let m = &mut *m.borrow_mut();
            let s = &mut m[bank][idx];
            if s.valid && s.tree == tree_id && s.key == *values {
                let leaf = s.leaf as usize;
                SEARCH_LAST.set((tree_id, Some(leaf)));
                SEARCH_MEMO_HITS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                leaf
            } else {
                let leaf = self.search(&self.root, values, last);
                SEARCH_LAST.set((tree_id, Some(leaf)));
                *s = SearchMemoSlot {
                    tree: tree_id,
                    key: *values,
                    leaf: leaf as u32,
                    valid: true,
                };
                leaf
            }
        })
    }
}

thread_local! {
    /// Vanilla RTree.lastResult — per-thread warm-start across chunks, keyed
    /// by the tree instance (vanilla keeps the ThreadLocal per RTree; sharing
    /// across trees could bias tie-breaks with a foreign leaf index).
    static SEARCH_LAST: Cell<(usize, Option<usize>)> = const { Cell::new((0, None)) };
    /// cont-202: direct-mapped search memo — DEFAULT OFF since cont-206.
    /// CRUS_BIOSEARCH_MEMO=1 opts back in.
    /// History: cont-201 pinned the RTree traversal at 5.8% + leaf_distance
    /// 1.7% of native CPU and the memo landed on the premise that the
    /// quantized climate tuples repeat heavily. cont-206 measured the premise
    /// FALSE on the production 26.3 walk (CRUS_BIOSEARCH_DIAG, the
    /// fill_biomes263 quart sequence): 30720 calls over 20 chunks — 1536.0
    /// DISTINCT tuples per chunk (= every call), consec=0, colrep=0,
    /// memo_hits=0 over the whole run. The preset's depth boxes are POINTS
    /// ([d,d], 7591/7594) so the depth field makes every quart's key unique;
    /// the legacy-path benefit was never individually isolated. The memo is
    /// pure overhead on the workload it was built for (+2.2% wall ON vs OFF,
    /// 0 hits) — the same verdict class as the cont-203-b2 isolation. Kept as
    /// an opt-in instrument, not removed, so the A/B stays reproducible.
    ///
    /// Parity note (only relevant when opted IN): vanilla search is a pure
    /// function of (values, warm-start leaf); a memo hit returns the leaf
    /// found under the warm start AT WRITE TIME. A fresh search under a
    /// different warm start can return a different leaf ONLY on an exact
    /// distance tie (strict < keeps the first candidate, the warm leaf is the
    /// initial candidate). Ties are empirically gated by the goldens + the
    /// window fill-bytes hash legs and by the biosearch_memo_matches_plain_search
    /// unit test below.
    /// cont-206: the table keeps the 17-bank layout of the A5-P variant
    /// (16 per-column banks + shared bank 16) — implemented, offline-measured
    /// NET-NEGATIVE (same 0% repeat structure), kept only as the opt-in
    /// instrument alongside the flat variant it replaced; nothing uses the
    /// banks while the memo is default OFF (find_value_col is dead code by
    /// verdict, retained so the P A/B stays reproducible).
    static SEARCH_MEMO: std::cell::RefCell<Box<[[SearchMemoSlot; SEARCH_MEMO_BANK_CAP]; SEARCH_MEMO_BANKS]>> =
        std::cell::RefCell::new(std::boxed::Box::new(
            [const { [SearchMemoSlot { tree: 0, key: [0; N_PARAMS], leaf: 0, valid: false }; SEARCH_MEMO_BANK_CAP] };
                SEARCH_MEMO_BANKS],
        ));
}

pub static SEARCH_MEMO_HITS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

/// Test/diag override: 0 = follow CRUS_BIOSEARCH_MEMO (default OFF since
/// cont-206 — 0% measured hit-rate on the 26.3 quart walk, see SEARCH_MEMO
/// doc), 1 = force off, 2 = force on. The per-call cost is one relaxed
/// atomic load.
pub static SEARCH_MEMO_FORCE: std::sync::atomic::AtomicU8 = std::sync::atomic::AtomicU8::new(0);

/// cont-206b A5-next: SIMD arena-search routing. 0 = follow CRUS_BIO_SIMD.
/// **DEFAULT OFF (opt-in =1)**: the offline A/B measured the SoA probe
/// NEUTRAL-TO-NEGATIVE (biome263bench SIMD 1.588 vs scalar 1.558, +2%; one
/// run 2.31 = cold-box outlier) — the scalar 7-term dist_sum is already
/// auto-vectorized by LLVM (the cont-206 branchless experiment drew the
/// same conclusion for Param::distance) and the SoA stream moves the same
/// bytes the packed spaces do, so the gather + buf round-trip only adds
/// uops. Kept as the bit-exact instrument (phase-4 of the biofold test
/// pins SIMD==scalar over 4096 tuples + a 14k depth sweep); the arena +
/// SoA layout stays as the groundwork for any future gather-friendly
/// redesign. 1 = force the scalar legacy search, 2 = force the SIMD arena.
pub static SEARCH_SIMD_FORCE: std::sync::atomic::AtomicU8 = std::sync::atomic::AtomicU8::new(0);

fn simd_state() -> u8 {
    match SEARCH_SIMD_FORCE.load(std::sync::atomic::Ordering::Relaxed) {
        1 => 1,
        2 => 2,
        _ => {
            static ON: std::sync::OnceLock<u8> = std::sync::OnceLock::new();
            *ON.get_or_init(|| {
                if std::env::var("CRUS_BIO_SIMD").map_or(false, |v| v == "1")
                    && cfg!(target_arch = "x86_64")
                    && std::arch::is_x86_feature_detected!("avx512f")
                    && std::arch::is_x86_feature_detected!("avx512dq")
                {
                    2
                } else {
                    1
                }
            })
        }
    }
}

/// Route gate for find_value: SIMD arena when state()==2, else the legacy
/// memo-bank path (memo default OFF = the plain scalar search).
#[inline]
fn simd_route_on() -> bool {
    simd_state() == 2
}

/// cont-206b A5-next: the SoA SIMD dist_sum kernel. Computes the full
/// 7-term wrapping distance sums for `k` children (8 lanes per chunk) into
/// `out`. Per lane: up = v-max, down = min-v, d = max(up,down).max(0)
/// (bit-identical to Param::distance — the census in the cont-206 instrument
/// leg proved the max-form equal on all 45564 preset boxes), sq = mullo (the
/// wrapping_mul of dist_sum), accumulate over dims (wrapping add — i64
/// modular addition is associative, the lane order cannot change bits).
#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx512f,avx512dq")]
unsafe fn simd_dist_block(
    soa: &[i64],
    off: usize,
    k: usize,
    values: &[i64; N_PARAMS],
    out: &mut [i64; 40],
) {
    use std::arch::x86_64::*;
    let chunks = k.div_ceil(8);
    let zero = _mm512_setzero_si512();
    let mut v = [zero; N_PARAMS];
    for d in 0..N_PARAMS {
        v[d] = _mm512_set1_epi64(values[d]);
    }
    for c in 0..chunks {
        let base = off + c * 112;
        let mut acc = zero;
        for d in 0..N_PARAMS {
            let mins = _mm512_loadu_si512(soa[base + d * 16..].as_ptr() as *const __m512i);
            let maxs = _mm512_loadu_si512(soa[base + d * 16 + 8..].as_ptr() as *const __m512i);
            let up = _mm512_sub_epi64(v[d], maxs);
            let down = _mm512_sub_epi64(mins, v[d]);
            let d1 = _mm512_max_epi64(up, down);
            let dd = _mm512_max_epi64(d1, zero);
            let sq = _mm512_mullo_epi64(dd, dd);
            acc = _mm512_add_epi64(acc, sq);
        }
        _mm512_storeu_si512(out[c * 8..].as_mut_ptr() as *mut __m512i, acc);
    }
}

/// cont-205 A5: per-column banks. Banks 0..15 serve the 26.3 quart fill walk
/// (one per quart column x*4+z), bank 16 = shared (deco JNI queries, surface).
const SEARCH_MEMO_BANKS: usize = 17;
const SEARCH_MEMO_BANK_CAP: usize = 256;
const SEARCH_MEMO_SHARED_BANK: usize = 16;
const SEARCH_MEMO_CAP: usize = SEARCH_MEMO_BANKS * SEARCH_MEMO_BANK_CAP;

#[derive(Clone, Copy)]
struct SearchMemoSlot {
    tree: usize,
    key: [i64; N_PARAMS],
    leaf: u32,
    valid: bool,
}

/// Diagnostic probe counter for the fold search (last call: probes<<32 | recs).
pub static FOLD_PROBE_OUT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

impl BiomeSourceData {
    /// cont-206 diag: arena size (should be ~entries + subtrees).
    pub fn arena_len(&self) -> usize {
        self.arena.len()
    }
    /// cont-206 diag: number of direct root children in the arena.
    pub fn root_children(&self) -> u32 {
        let r = &self.arena[0];
        r.ch1.saturating_sub(r.ch0)
    }
    /// cont-206 diag: entries count.
    pub fn entries_len(&self) -> usize {
        self.entries.len()
    }
}

#[inline]
fn memo_on() -> bool {
    match SEARCH_MEMO_FORCE.load(std::sync::atomic::Ordering::Relaxed) {
        1 => false,
        2 => true,
        _ => {
            static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
            *ON.get_or_init(|| std::env::var("CRUS_BIOSEARCH_MEMO").ok().as_deref() == Some("1"))
        }
    }
}

#[inline]
fn memo_slot_idx(tree: usize, values: &[i64; N_PARAMS]) -> usize {
    // OvHasher multiply-xor mix (cont-201) over the i64 tuple + tree id.
    let mut h = (tree as u64).rotate_left(17) ^ 0x9E37_79B9_7F4A_7C15;
    for &v in values {
        h = (h
            ^ ((v as u64).wrapping_mul(0x9E37_79B9_7F4A_7C15))
            ^ (((v as u64) >> 32).wrapping_mul(0xC2B2_AE3D_27D4_EB4F)))
            .rotate_left(29);
    }
    (h >> 8) as usize & (SEARCH_MEMO_BANK_CAP - 1)
}

/// Diagnostic timers (ns, accumulated; reset by the caller).
pub static SEARCH_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
pub static EVAL_NS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

// ---------------------------------------------------------------------------
// Climate sampling + per-chunk fill
// ---------------------------------------------------------------------------

pub struct ClimateDFs {
    /// Router arena indices: temperature, vegetation, continents, erosion,
    /// depth, ridges.
    pub idx: [u32; 6],
    /// Per-field compile-time y-invariance (Direct mode). Fields flagged
    /// true may reuse the per-column (x, z) quart value across all y.
    pub y_invariant: [bool; 6],
}

impl ClimateDFs {
    pub fn from_router(
        router: &std::collections::HashMap<String, u32>,
        env: &crate::density::Env,
        compiled: &crate::density::Compiled,
    ) -> Option<ClimateDFs> {
        let g = |k: &str| router.get(k).copied();
        let idx = [
            g("temperature")?,
            g("vegetation")?,
            g("continents")?,
            g("erosion")?,
            g("depth")?,
            g("ridges")?,
        ];
        let y_invariant = std::array::from_fn(|i| env.df_y_invariant(compiled, idx[i]));
        Some(ClimateDFs { idx, y_invariant })
    }
}

/// Fill the chunk's biome quart indexes in the exact vanilla
/// fillBiomesFromNoise order (sections ascending; x, y, z within a section).
/// out.len() must be sections * 64; layout: out[s*64 + x*16 + y*4 + z].
pub fn fill_biomes(
    src: &BiomeSourceData,
    climate: &ClimateDFs,
    env: &crate::density::Env,
    compiled: &crate::density::Compiled,
    cx: i32,
    cz: i32,
    out: &mut [i32],
) {
    let height = env.wg.height as usize;
    let sections = height / 16;
    let quart_x0 = cx * 4;
    let quart_z0 = cz * 4;
    let quart_y0_base = env.wg.min_y / 4;
    let interp = InterpState::new(compiled.interp_slots, 4, height / 8);
    // Climate DFs: per (x, z) quart column the 5 y-independent fields are
    // evaluated once; depth is per quart (y-dependent).
    let mut col_cache: [Option<[i64; 6]>; 16] = Default::default(); // [x*4+z]
    // Scalar CSE + column cache (y-invariant Cache2d/FlatCache subtrees —
    // e.g. the terrain offset forest under depth) across all quart evals.
    let mut memo = crate::density::MemoCtx::new(compiled.arena.len())
        .with_cols(compiled.col_count as usize);
    for sy in 0..sections {
        let quart_y0 = quart_y0_base + (sy as i32) * 4;
        for i1 in 0..4i32 {
            for i2 in 0..4i32 {
                for i3 in 0..4i32 {
                    let qx = quart_x0 + i1;
                    let qz = quart_z0 + i3;
                    let col = (i1 * 4 + i3) as usize;
                    let qy = quart_y0 + i2;
                    let pt = Pt {
                        x: qx * 4,
                        y: qy * 4,
                        z: qz * 4,
                    };
                    // Per-column cached fields; y-variant fields (per the
                    // compile-time check) re-evaluate at every quart.
                    let cached = climate.y_invariant;
                    let t_eval = std::time::Instant::now();
                    memo.next_serial();
                    let getq = |fi: usize| -> i64 {
                        quantize(env.eval(
                            compiled,
                            climate.idx[fi],
                            pt,
                            Mode::Direct,
                            &interp,
                            Some(&memo),
                        ))
                    };
                    let cols = if let Some(c) = col_cache[col] {
                        c
                    } else {
                        let mut c = [0i64; 6];
                        for fi in 0..6usize {
                            if fi == 4 {
                                continue; // depth is per-quart below
                            }
                            c[fi] = getq(fi);
                        }
                        col_cache[col] = Some(c);
                        c
                    };
                    let depth = getq(4);
                    let pick = |fi: usize| -> i64 {
                        if fi == 4 {
                            depth
                        } else if cached[fi] {
                            cols[fi]
                        } else {
                            getq(fi)
                        }
                    };
                    let values = [
                        pick(0), // temperature
                        pick(1), // humidity (vegetation)
                        pick(2), // continentalness (continents)
                        pick(3), // erosion
                        depth,   // depth
                        pick(5), // weirdness (ridges)
                        0,       // offset
                    ];
                    EVAL_NS.fetch_add(t_eval.elapsed().as_nanos() as u64, std::sync::atomic::Ordering::Relaxed);
                    let t_search = std::time::Instant::now();
                    let leaf = src.find_value(&values);
                    SEARCH_NS.fetch_add(t_search.elapsed().as_nanos() as u64, std::sync::atomic::Ordering::Relaxed);
                    let bi = src.entries[leaf].biome_idx as i32;
                    out[sy * 64 + (i1 as usize) * 16 + (i2 as usize) * 4 + i3 as usize] = bi;
                }
            }
        }
    }
}

/// Public quantize wrapper for diagnostics (climprobe).
pub fn quantize_pub(v: f64) -> i64 {
    quantize(v)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::Ordering;

    /// cont-202: the search memo must reproduce the plain warm-start search
    /// leaf-for-leaf. Phase 3 is the tie-break risk scenario: the memo is
    /// warmed by a REVERSED query chain (leaves found under foreign warm
    /// starts) and then re-queried in the forward order — every memo hit must
    /// equal the fresh plain-chain reference leaf.
    #[test]
    fn biosearch_memo_matches_plain_search() {
        let src = BiomeSourceData::from_params263(include_str!("params263_overworld.json"))
            .expect("preset parse");

        // deterministic xorshift over the quantized climate ranges
        let mut st: u64 = 0x243F_6A88_85A3_08D3;
        let mut next = move || {
            st ^= st << 13;
            st ^= st >> 7;
            st ^= st << 17;
            st
        };
        let mut tuples: Vec<[i64; N_PARAMS]> = Vec::with_capacity(4096);
        for _ in 0..4096 {
            tuples.push([
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 100_000) - 50_000,
                (next() as i64 % 200_000) - 100_000,
                0,
            ]);
        }

        let clear_memo = || {
            SEARCH_MEMO.with(|m| {
                for bank in m.borrow_mut().iter_mut() {
                    for s in bank.iter_mut() {
                        *s = SearchMemoSlot { tree: 0, key: [0; N_PARAMS], leaf: 0, valid: false };
                    }
                }
            });
            SEARCH_LAST.set((0, None));
        };

        // phase 1: reference plain chain (memo off, SIMD off = the true
        // scalar legacy search)
        SEARCH_MEMO_FORCE.store(1, Ordering::Relaxed);
        SEARCH_SIMD_FORCE.store(1, Ordering::Relaxed); // memo test must hit the memo-bank path, not the SIMD arena
        clear_memo();
        let plain_a: Vec<usize> = tuples.iter().map(|v| src.find_value(v)).collect();

        // phase 2: same-order memo chain — every leaf must equal the reference
        SEARCH_MEMO_FORCE.store(2, Ordering::Relaxed);
        clear_memo();
        for (i, v) in tuples.iter().enumerate() {
            assert_eq!(src.find_value(v), plain_a[i], "memo same-order leaf {i}");
        }

        // phase 3: warm the memo with the REVERSED chain (foreign warm
        // starts), then re-query FORWARD — the tie-break risk scenario
        SEARCH_MEMO_FORCE.store(2, Ordering::Relaxed);
        clear_memo();
        let rev: Vec<[i64; N_PARAMS]> = tuples.iter().rev().copied().collect();
        for v in &rev {
            src.find_value(v);
        }
        for (i, v) in tuples.iter().enumerate() {
            assert_eq!(src.find_value(v), plain_a[i], "foreign-chain memo leaf {i}");
        }

        // phase 4: a second identical tree must never share slots
        let src2 = BiomeSourceData::from_params263(include_str!("params263_overworld.json"))
            .expect("preset parse 2");
        SEARCH_MEMO_FORCE.store(2, Ordering::Relaxed);
        clear_memo();
        for (i, v) in tuples.iter().enumerate() {
            assert_eq!(src.find_value(v), plain_a[i], "tree1 leaf {i}");
            assert_eq!(src2.find_value(v), plain_a[i], "tree2 leaf {i} (identical tree)");
        }

        // phase 5 (cont-205 A5): the per-column banks must behave identically
        // — same-order chain, foreign (reversed) warm chain, and every column
        // bank against the plain reference.
        SEARCH_MEMO_FORCE.store(2, Ordering::Relaxed);
        clear_memo();
        for (i, v) in tuples.iter().enumerate() {
            let col = i % 16;
            assert_eq!(src.find_value_col(col, v), plain_a[i], "banked same-order leaf {i}");
        }
        clear_memo();
        for v in &rev {
            src.find_value_col(7, v);
        }
        for (i, v) in tuples.iter().enumerate() {
            let col = i % 16;
            assert_eq!(src.find_value_col(col, v), plain_a[i], "banked foreign-chain leaf {i}");
        }
        SEARCH_MEMO_FORCE.store(0, Ordering::Relaxed);
        SEARCH_SIMD_FORCE.store(0, Ordering::Relaxed);
        clear_memo();
    }

    /// cont-206 A5-final: the column-folded arena search must reproduce the
    /// plain RTree search leaf-for-leaf — fresh warm chains, foreign warm
    /// chains, and across column folds (the fold is exact by i64 wrapping
    /// associativity; this test pins it empirically over the quantized
    /// climate domain including depth-axis sweeps).
    #[test]
    fn biofold_arena_matches_plain_search() {
        let src = BiomeSourceData::from_params263(include_str!("params263_overworld.json"))
            .expect("preset parse");
        let mut st: u64 = 0x9E37_79B9_7F4A_7C15;
        let mut next = move || {
            st ^= st << 13;
            st ^= st >> 7;
            st ^= st << 17;
            st
        };
        let mut plain_ref: Vec<usize> = Vec::new();
        // phase 1: plain reference chain (memo off, SIMD off = true scalar)
        SEARCH_MEMO_FORCE.store(1, Ordering::Relaxed);
        SEARCH_SIMD_FORCE.store(1, Ordering::Relaxed);
        SEARCH_LAST.set((0, None));
        let mut tuples: Vec<[i64; N_PARAMS]> = Vec::with_capacity(4096);
        for _ in 0..4096 {
            tuples.push([
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 200_000) - 100_000,
                (next() as i64 % 100_000) - 50_000,
                (next() as i64 % 200_000) - 100_000,
                0,
            ]);
        }
        for v in &tuples {
            plain_ref.push(src.find_value(v));
        }
        // phase 2: fold chain over the SAME tuple sequence — each fold uses
        // the tuple's own 6 non-depth params as the column (self-consistent);
        // the chain evolves identically iff every leaf matches the reference.
        SEARCH_LAST.set((0, None));
        for (i, v) in tuples.iter().enumerate() {
            let col_v = [v[0], v[1], v[2], v[3], 0, v[5], 0];
            let cdist = src.col_fold_dist(&col_v);
            assert_eq!(
                src.find_value_fold(&cdist, v),
                plain_ref[i],
                "folded==plain, tuple {i}"
            );
        }
        // phase 3: depth-sweep walk under one column fold (the fill walk
        // shape): consecutive depths with a shared warm chain
        SEARCH_LAST.set((0, None));
        let col_v = [-80_000, 20_000, -10_000, 5_000, 0, 30_000, 0];
        let cdist = src.col_fold_dist(&col_v);
        for d in (-50_000..50_000).step_by(7) {
            let t = [col_v[0], col_v[1], col_v[2], col_v[3], d, col_v[5], 0];
            let plain = src.find_value(&t);
            assert_eq!(src.find_value_fold(&cdist, &t), plain, "depth sweep {d}");
        }
        // phase 4 (cont-206b A5-next): the SoA SIMD arena search must equal
        // the scalar reference on the same tuple sequence (same chain
        // evolution — the chain only stays identical if every leaf matches).
        SEARCH_SIMD_FORCE.store(2, Ordering::Relaxed);
        SEARCH_LAST.set((0, None));
        for (i, v) in tuples.iter().enumerate() {
            assert_eq!(src.find_value(v), plain_ref[i], "simd==scalar, tuple {i}");
        }
        SEARCH_LAST.set((0, None));
        for d in (-50_000..50_000).step_by(7) {
            let t = [col_v[0], col_v[1], col_v[2], col_v[3], d, col_v[5], 0];
            assert_eq!(src.find_value(&t), src.find_value_plain(&t), "simd depth {d}");
        }
        SEARCH_SIMD_FORCE.store(0, Ordering::Relaxed);
        SEARCH_MEMO_FORCE.store(0, Ordering::Relaxed);
        SEARCH_LAST.set((0, None));
    }
}
