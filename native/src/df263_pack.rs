//! df263_pack.rs — pack-exact 26.3 router (cont-192).
//!
//! Compiles the DATAPACK's density-function JSON trees (Tectonic's
//! minecraft:overworld/noise_router/* overrides + their tectonic:/terralith:
//! transitive refs) into the df263 f32 engine. The pack trees were authored
//! for the 1.21.x schema, so the compiler carries the 1.21.x node semantics
//! beside the 26.3 vanilla nodes:
//!   * y_clamped_gradient      -> Gradient{axis:Y, clamp} (algebraically
//!     identical form; f32 rounding inside the accepted budget),
//!   * cache_2d                -> SliceY{y=0}   (1.21.8 Cache2D samples y=0),
//!   * cache_once / cache      -> Cache{id}     (per-position pure memo),
//!   * flat_cache              -> FlatCache     (per-CELL corner pre-image),
//!   * shifted_noise           -> Shifted       (1.21.8 coord form (x+sx)*s —
//!     the 26.3 ShiftedXz applies the scale differently when xz_scale != 1),
//!   * weird_scaled_sampler    -> WeirdScaled   (d*|noise(p/d)| mapper),
//!   * blend_alpha/blend_offset -> Constant(1.0)/Constant(0.0) (the pregen
//!     Blender is empty — identical to the vanilla builder's choice),
//!   * blend_density           -> BlendDensity,
//!   * beardifier              -> Beard (context-bound, same as vanilla).
//!
//! Noise params: pack files use the OLD schema {firstOctave|first_octave,
//! amplitudes[]} — converted to NormalNoiseParameters{base_amplitude:1.0,
//! base_octave:firstOctave, octave_count:len, amplitude_modifiers:amplitudes,
//! normalize:Legacy} — byte-identical octave ladder + the legacy value_factor
//! (compute_parity_normalization_factor) to the 1.21.8 NormalNoise. Vanilla
//! manifest files (new schema) parse as-is with normalize:Enabled.
//!
//! Seeding mirrors the live legacy engine (density.rs Env): root = XRS(seed),
//! root_factory = root.fork_positional(), noise src = root_factory
//! .from_hash_of(<id as written>) — the full namespaced id, pack namespaces
//! included. This is the parity anchor contract (the pack-exact fill must be
//! value-comparable to the legacy pack terrain).

use std::collections::HashMap;
use std::sync::Arc;

use crate::df263::{
    Axis, BinOp, DfSam263, N263, NoiseFactory263, SamRef, SplineRef, Tiling, UnOp,
};

#[inline]
fn sam(a: DfSam263) -> SamRef {
    Arc::new(a)
}
use crate::json::{parse, Json};
use crate::n263::{Normalization, NormalNoiseParameters};
use crate::rng::{XoroshiroPositionalRandomFactory, XoroshiroRandomSource};
use crate::worldgen::Assets;

// ---------------------------------------------------------------- helpers

fn err<T>(msg: String) -> Result<T, String> {
    Err(msg)
}

fn req_field<'a>(v: &'a Json, key: &str, ctx: &str) -> Result<&'a Json, String> {
    v.get(key).ok_or_else(|| format!("{ctx}: missing field {key}"))
}

fn req_num(v: &Json, key: &str, ctx: &str) -> Result<f64, String> {
    req_field(v, key, ctx)?
        .as_f64()
        .ok_or_else(|| format!("{ctx}: field {key} is not a number"))
}

/// Dual-schema field read: the 26.3 manifest forms (left/right/input/min/max)
/// and the 1.21.8 pack forms (argument1/argument2/argument/min_inclusive/...)
/// both appear in the merged graph.
fn field2<'a>(v: &'a Json, k263: &str, k1218: &str, ctx: &str) -> Result<&'a Json, String> {
    v.get(k263)
        .or_else(|| v.get(k1218))
        .ok_or_else(|| format!("{ctx}: missing field {k263}/{k1218}"))
}

fn field3<'a>(v: &'a Json, k263: &str, k1218: &str, alt: &str, ctx: &str) -> Result<&'a Json, String> {
    v.get(k263)
        .or_else(|| v.get(k1218))
        .or_else(|| v.get(alt))
        .ok_or_else(|| format!("{ctx}: missing field {k263}/{k1218}/{alt}"))
}

// ---------------------------------------------------------------- compiler

pub struct PackCompiler<'a> {
    seed: i64,
    assets: &'a Assets,
    /// RandomState root fork: noise instances seed from HERE (from_hash_of per
    /// full id) — mirrors density.rs Env::with_worldgen.
    root_factory: XoroshiroPositionalRandomFactory,
    noises: HashMap<String, Arc<N263>>,
    /// Named DF memo: id -> compiled sampler.
    dfs: HashMap<String, SamRef>,
    /// In-progress named ids (cycle guard — the vanilla loader rejects cycles).
    in_progress: Vec<String>,
    /// 26.3 noise factory for the BLEND/blended constructions (BlendedNoise).
    pub factory: NoiseFactory263,
    next_cache: u32,
    depth: u32,
}

pub struct PackAquifer263 {
    pub barrier: SamRef,
    pub floodedness: SamRef,
    pub spread: SamRef,
    pub lava: SamRef,
    pub exclusion: Option<SamRef>,
    pub surface_level: Option<SamRef>,
}

pub struct PackRouter263 {
    pub final_density: SamRef,
    /// The old-schema aquifer-surface scan input (1.21.8 semantics: the
    /// top-down initial-density scan at 0.390625 — expressed as a
    /// find_top_surface DF by Gen263::new_pack).
    pub initial_density: SamRef,
    pub aquifer: PackAquifer263,
    /// climate six (temperature, vegetation, continents, erosion, depth,
    /// ridges) — the pack trees, for the Gen263 climate slots.
    pub climate: [SamRef; 6],
}

impl<'a> PackCompiler<'a> {
    pub fn new(seed: i64, assets: &'a Assets) -> Self {
        let mut root = XoroshiroRandomSource::new(seed);
        let root_factory = root.fork_positional();
        PackCompiler {
            seed,
            assets,
            root_factory,
            noises: HashMap::new(),
            dfs: HashMap::new(),
            in_progress: Vec::new(),
            factory: NoiseFactory263::new(seed),
            next_cache: 0,
            depth: 0,
        }
    }

    fn cache(&mut self, a: SamRef) -> SamRef {
        let id = self.next_cache;
        self.next_cache += 1;
        sam(DfSam263::Cache { id, a })
    }

    // ------------------------------------------------------ noise params

    /// Old schema {firstOctave|first_octave, amplitudes[]} ->
    /// {base_amplitude:1.0, base_octave, octave_count, modifiers, Legacy}.
    /// New schema (26.3 manifest) parses as-is with normalize:Enabled.
    pub fn noise_params_from_assets(assets: &Assets, id: &str) -> Result<NormalNoiseParameters, String> {
        let (ns, short) = id
            .split_once(':')
            .ok_or_else(|| format!("noise id without namespace: {id}"))?;
        let path = format!("{ns}/worldgen/noise/{short}.json");
        let bytes = assets
            .get(&path)
            .ok_or_else(|| format!("noise params missing: {id} ({path})"))?;
        let text = std::str::from_utf8(bytes).map_err(|e| format!("{path}: utf8 {e}"))?;
        let j = parse(text).map_err(|e| format!("{path}: json {e}"))?;
        // old schema first (pack files)
        if let Some(amps) = j.get("amplitudes") {
            let arr = amps
                .as_arr()
                .ok_or_else(|| format!("{path}: amplitudes not an array"))?;
            let amplitudes: Vec<f64> = arr
                .iter()
                .map(|v| v.as_f64().unwrap_or(0.0))
                .collect();
            let first_octave = j
                .get("firstOctave")
                .or_else(|| j.get("first_octave"))
                .and_then(|v| v.as_i32())
                .ok_or_else(|| format!("{path}: missing firstOctave"))?;
            return Ok(NormalNoiseParameters {
                base_amplitude: 1.0,
                base_octave: first_octave,
                octave_count: amplitudes.len() as i32,
                normalize: Normalization::Legacy,
                amplitude_modifiers: amplitudes,
            });
        }
        // new schema (26.3 manifest)
        let base_amplitude = j
            .get("base_amplitude")
            .and_then(|v| v.as_f64())
            .ok_or_else(|| format!("{path}: missing base_amplitude"))?;
        let base_octave = j
            .get("base_octave")
            .and_then(|v| v.as_i32())
            .ok_or_else(|| format!("{path}: missing base_octave"))?;
        let octave_count = j.get("octave_count").and_then(|v| v.as_i32()).unwrap_or(1);
        let mods: Vec<f64> = match j.get("amplitude_modifiers") {
            Some(Json::Arr(a)) => a.iter().filter_map(|v| v.as_f64()).collect(),
            _ => Vec::new(),
        };
        Ok(NormalNoiseParameters {
            base_amplitude,
            base_octave,
            octave_count,
            normalize: Normalization::Enabled,
            amplitude_modifiers: mods,
        })
    }

    /// Noise instance per full id, seeded like the legacy Env.
    pub fn noise(&mut self, id: &str) -> Result<Arc<N263>, String> {
        // bare ids default to minecraft: (registry semantics)
        let id_owned;
        let id = match id.split_once(':') {
            Some(_) => id,
            None => {
                id_owned = format!("minecraft:{id}");
                id_owned.as_str()
            }
        };
        if let Some(n) = self.noises.get(id) {
            return Ok(n.clone());
        }
        let params = Self::noise_params_from_assets(self.assets, id)?;
        let mut src = self.root_factory.from_hash_of(id);
        let n = Arc::new(N263::Normal(NormalNoise263::new(params, &mut src)));
        self.noises.insert(id.to_string(), n.clone());
        Ok(n)
    }

    // ------------------------------------------------------ df resolution

    pub fn df(&mut self, id: &str) -> Result<SamRef, String> {
        if let Some(s) = self.dfs.get(id) {
            return Ok(s.clone());
        }
        if self.in_progress.iter().any(|s| s == id) {
            return err(format!("density function cycle at {id}"));
        }
        let (ns, short) = id
            .split_once(':')
            .ok_or_else(|| format!("df id without namespace: {id}"))?;
        let path = format!("{ns}/worldgen/density_function/{short}.json");
        let bytes = self
            .assets
            .get(&path)
            .ok_or_else(|| format!("density function missing: {id} ({path})"))?;
        let text = std::str::from_utf8(bytes).map_err(|e| format!("{path}: utf8 {e}"))?;
        let j = parse(text).map_err(|e| format!("{path}: json {e}"))?;
        self.in_progress.push(id.to_string());
        self.depth += 1;
        let res = self.compile(&j);
        self.depth -= 1;
        self.in_progress.pop();
        let s = res?;
        self.dfs.insert(id.to_string(), s.clone());
        Ok(s)
    }

    /// A "df value": bare number | string ref | object tree.
    fn compile_value(&mut self, v: &Json, ctx: &str) -> Result<SamRef, String> {
        match v {
            Json::Num(n) => Ok(sam(DfSam263::Constant(*n as f32))),
            Json::Str(s) => {
                if let Some(rest) = s.strip_prefix("material:") {
                    // material-rule refs only appear in surface rules — not
                    // reachable from the router; error loudly.
                    return err(format!("{ctx}: material ref {rest} in a router tree"));
                }
                // bare ids default to the minecraft namespace (registry
                // semantics — pack trees write "overworld/ridges" etc.)
                match s.split_once(':') {
                    Some(_) => self.df(s),
                    None => self.df(&format!("minecraft:{s}")),
                }
            }
            Json::Obj(_) => self.compile(v),
            other => err(format!("{ctx}: unsupported df value {other:?}")),
        }
    }

    // ------------------------------------------------------ binary folds

    fn fold_bin(&mut self, kind: BinOp, children: &[&Json], ctx: &str) -> Result<SamRef, String> {
        // 1.21.8 codec: argument1/argument2; "arguments" arrays are the
        // defensive left-fold form (legacy density.rs fold note: vanilla does
        // NOT fold — left-associated chain).
        let list: Vec<&Json> = match children {
            [] => return err(format!("{ctx}: no arguments")),
            [a, b] => vec![*a, *b],
            many => many.to_vec(),
        };
        let mut acc = self.compile_value(list[0], ctx)?;
        for item in &list[1..] {
            let rhs = self.compile_value(item, ctx)?;
            acc = self.combine(kind, acc, rhs);
        }
        Ok(acc)
    }

    /// Combine with the engine's const shortcut forms (mirrors the vanilla
    /// builder helpers; f32 semantics of the engine's Const* nodes). The
    /// non-const side rides the Const* node itself; the dropped side exists
    /// only in the (Const, Const) arm which folds to a Constant.
    fn combine(&mut self, kind: BinOp, l: SamRef, r: SamRef) -> SamRef {
        match (kind, &*l, &*r) {
            (k, DfSam263::Constant(a), DfSam263::Constant(b)) => sam(DfSam263::Constant(match k {
                BinOp::Add => a + b,
                BinOp::Sub => a - b,
                BinOp::Mul => a * b,
                BinOp::Div => a / b,
                BinOp::Min => a.min(*b),
                BinOp::Max => a.max(*b),
            })),
            (k, DfSam263::Constant(a), _) => sam(match k {
                BinOp::Add => DfSam263::ConstAdd { a: r, c: *a },
                BinOp::Sub => DfSam263::ConstSub { c: *a, a: r },
                BinOp::Mul => DfSam263::ConstMul { a: r, c: *a },
                BinOp::Div => DfSam263::ConstDiv { c: *a, a: r },
                BinOp::Min => DfSam263::ConstMin { a: r, c: *a },
                BinOp::Max => DfSam263::ConstMax { a: r, c: *a },
            }),
            (k, _, DfSam263::Constant(b)) => sam(match k {
                BinOp::Add => DfSam263::ConstAdd { a: l, c: *b },
                BinOp::Sub => DfSam263::ConstAdd { a: l, c: -*b },
                BinOp::Mul => DfSam263::ConstMul { a: l, c: *b },
                BinOp::Div => DfSam263::ConstMul { a: l, c: 1.0 / *b },
                BinOp::Min => DfSam263::ConstMin { a: l, c: *b },
                BinOp::Max => DfSam263::ConstMax { a: l, c: *b },
            }),
            (k, _, _) => sam(DfSam263::Binary {
                op: k,
                l,
                r,
                r_bound: 0.0,
            }),
        }
    }

    // ------------------------------------------------------ splines

    /// Spline payload: {"coordinate": df, "points":[{location, derivative,
    /// value}]}. value = number | nested spline payload. Returns the engine
    /// SplineRef tree; slot numbering = DFS pre-order (root coord = slot 0),
    /// matching collect_coords.
    fn compile_spline_payload(&mut self, inner: &Json, ctx: &str, slot: &mut usize) -> Result<SplineRef, String> {
        let coordinate = self.compile_value(req_field(inner, "coordinate", ctx)?, ctx)?;
        let my_slot = *slot;
        *slot += 1;
        let pts = req_field(inner, "points", ctx)?
            .as_arr()
            .ok_or_else(|| format!("{ctx}: points not an array"))?;
        if pts.is_empty() {
            return err(format!("{ctx}: spline with no points"));
        }
        let mut locations = Vec::with_capacity(pts.len());
        let mut derivatives = Vec::with_capacity(pts.len());
        let mut values = Vec::with_capacity(pts.len());
        for p in pts {
            let location = req_num(p, "location", ctx)? as f32;
            let derivative = p
                .get("derivative")
                .and_then(|v| v.as_f64())
                .unwrap_or(0.0) as f32;
            let value = match p.get("value") {
                Some(Json::Num(n)) => SplineRef::Constant(*n as f32),
                Some(Json::Obj(_)) => {
                    let v = self.compile_spline_payload(p.get("value").unwrap(), ctx, slot)?;
                    v
                }
                Some(other) => return err(format!("{ctx}: unsupported spline value {other:?}")),
                None => return err(format!("{ctx}: spline point missing value")),
            };
            locations.push(location);
            derivatives.push(derivative);
            values.push(value);
        }
        Ok(SplineRef::Multi {
            coord_slot: my_slot,
            coord: coordinate,
            locations,
            derivatives,
            values,
        })
    }

    // ------------------------------------------------------ main compile

    pub fn compile(&mut self, v: &Json) -> Result<SamRef, String> {
        if self.depth > 512 {
            return err("density function tree too deep".into());
        }
        let ty = match v.get("type").and_then(|t| t.as_str()) {
            Some(t) if t.starts_with("minecraft:") => t.to_string(),
            Some(t) => format!("minecraft:{t}"),
            None => {
                // typeless nested spline payload (1.21.8 schema quirk)
                if v.get("coordinate").is_some() && v.get("points").is_some() {
                    let mut slot = 0usize;
                    let root = self.compile_spline_payload(v, "spline", &mut slot)?;
                    return Ok(self.spline_from_root(root, slot));
                }
                return err("density function without type".into());
            }
        };
        self.depth += 1;
        let res = self.compile_typed(v, &ty);
        self.depth -= 1;
        res
    }

    fn spline_from_root(&mut self, root: SplineRef, slot_count: usize) -> SamRef {
        // The root payload compiled to a Multi carrying coord_slot 0; the
        // engine's DfSam263::Spline wants (coord, locations, derivatives,
        // values) + values with slots >= 1. Strip the root Multi.
        if let SplineRef::Multi {
            coord,
            locations,
            derivatives,
            values,
            ..
        } = root
        {
            let _ = slot_count;
            return sam(DfSam263::Spline {
                coord,
                locations,
                derivatives,
                values,
            });
        }
        unreachable!("root spline is always Multi")
    }

    fn compile_typed(&mut self, v: &Json, ty: &str) -> Result<SamRef, String> {
        let ctx = ty;
        match ty {
            "minecraft:constant" => {
                let n = req_num(v, "argument", ctx)?;
                Ok(sam(DfSam263::Constant(n as f32)))
            }
            "minecraft:noise" => {
                let noise = self.noise(req_field(v, "noise", ctx)?.as_str().ok_or_else(|| {
                    format!("{ctx}: noise ref is not a string")
                })?)?;
                let xz_scale = req_num(v, "xz_scale", ctx)?;
                let y_scale = req_num(v, "y_scale", ctx)?;
                // 26.3 inline shifted form: noise|shift_x|shift_z|xz_scale|y_scale
                // (ShiftedXz semantics — scale on the coord, raw shift added).
                if let (Some(sx), Some(sz)) = (v.get("shift_x"), v.get("shift_z")) {
                    let shift_x = self.compile_value(sx, ctx)?;
                    let shift_z = self.compile_value(sz, ctx)?;
                    return Ok(sam(DfSam263::ShiftedXz {
                        shift_x,
                        shift_z,
                        noise,
                        xz_scale,
                        y_scale,
                    }));
                }
                Ok(sam(DfSam263::Noise {
                    noise,
                    xz_scale,
                    y_scale,
                }))
            }
            "minecraft:shifted_noise" => {
                let noise = self.noise(req_field(v, "noise", ctx)?.as_str().ok_or_else(|| {
                    format!("{ctx}: noise ref is not a string")
                })?)?;
                let xz_scale = req_num(v, "xz_scale", ctx)?;
                let y_scale = req_num(v, "y_scale", ctx)?;
                let shift_x = self.compile_value(req_field(v, "shift_x", ctx)?, ctx)?;
                let shift_y = self.compile_value(req_field(v, "shift_y", ctx)?, ctx)?;
                let shift_z = self.compile_value(req_field(v, "shift_z", ctx)?, ctx)?;
                // The 1.21.8 coord form is the ONLY exact semantics for pack
                // trees; route through the Shifted node unconditionally.
                Ok(sam(DfSam263::Shifted {
                    shift_x,
                    shift_y,
                    shift_z,
                    noise,
                    xz_scale,
                    y_scale,
                }))
            }
            "minecraft:shift_a" | "minecraft:shift_b" => {
                // "argument" (1.21.8) / "noise" (26.3) is a NOISE id (not a
                // df). 1.21.8 ShiftA: noise.get(x*0.25, 0, z*0.25)*4 — the
                // engine's ShiftB node implements the transposed 26.3 form;
                // ShiftA compiles to ConstMul(Noise(0.25/0.0), 4.0) like the
                // vanilla builder's shift_x.
                let nref = field2(v, "noise", "argument", ctx)?;
                let noise = self
                    .noise(nref.as_str().ok_or_else(|| {
                        format!("{ctx}: noise ref is not a string")
                    })?)?;
                if ty == "minecraft:shift_b" {
                    return Ok(sam(DfSam263::ShiftB { noise }));
                }
                let n = sam(DfSam263::Noise {
                    noise,
                    xz_scale: 0.25,
                    y_scale: 0.0,
                });
                Ok(sam(DfSam263::ConstMul { a: n, c: 4.0 }))
            }
            "minecraft:blend_alpha" => Ok(sam(DfSam263::Constant(1.0))),
            "minecraft:blend_offset" => Ok(sam(DfSam263::Constant(0.0))),
            "minecraft:blend_density" => {
                let a = self.compile_value(field2(v, "input", "argument", ctx)?, ctx)?;
                Ok(sam(DfSam263::BlendDensity { a }))
            }
            "minecraft:beardifier" => Ok(sam(DfSam263::Beard)),
            "minecraft:clamp" => {
                // 26.3 {input,max,min} / 1.21.8 {input,min_inclusive,max_inclusive}
                let a = self.compile_value(field2(v, "input", "input", ctx)?, ctx)?;
                let min = field2(v, "min", "min_inclusive", ctx)?
                    .as_f64()
                    .ok_or_else(|| format!("{ctx}: clamp min not a number"))? as f32;
                let max = field2(v, "max", "max_inclusive", ctx)?
                    .as_f64()
                    .ok_or_else(|| format!("{ctx}: clamp max not a number"))? as f32;
                Ok(sam(DfSam263::Clamp { a, min, max }))
            }
            "minecraft:abs" => self.unary2(v, UnOp::Abs, ctx),
            "minecraft:square" => self.unary2(v, UnOp::Square, ctx),
            "minecraft:cube" => self.unary2(v, UnOp::Cube, ctx),
            "minecraft:half_negative" => self.unary2(v, UnOp::HalfNegative, ctx),
            "minecraft:quarter_negative" => self.unary2(v, UnOp::QuarterNegative, ctx),
            "minecraft:squeeze" => self.unary2(v, UnOp::Squeeze, ctx),
            "minecraft:negate" | "minecraft:invert" => self.unary2(v, UnOp::Negate, ctx),
            "minecraft:log" => self.unary2(v, UnOp::Log, ctx),
            "minecraft:sign" => self.unary2(v, UnOp::Sign, ctx),
            "minecraft:reciprocal" => self.unary2(v, UnOp::Reciprocal, ctx),
            "minecraft:add" => {
                // dual schema: 26.3 left/right, 1.21.8 argument1/argument2,
                // plus the n-ary "arguments" array (left-associated fold).
                let kids: Vec<&Json> = match v.get("arguments") {
                    Some(Json::Arr(arr)) => arr.iter().collect(),
                    _ => vec![
                        field2(v, "left", "argument1", ctx)?,
                        field2(v, "right", "argument2", ctx)?,
                    ],
                };
                self.fold_bin(BinOp::Add, &kids, ctx)
            }
            "minecraft:mul" => {
                // dual schema: 26.3 left/right, 1.21.8 argument1/argument2,
                // plus the n-ary "arguments" array (left-associated fold).
                let kids: Vec<&Json> = match v.get("arguments") {
                    Some(Json::Arr(arr)) => arr.iter().collect(),
                    _ => vec![
                        field2(v, "left", "argument1", ctx)?,
                        field2(v, "right", "argument2", ctx)?,
                    ],
                };
                self.fold_bin(BinOp::Mul, &kids, ctx)
            }
            "minecraft:min" => {
                // dual schema: 26.3 left/right, 1.21.8 argument1/argument2,
                // plus the n-ary "arguments" array (left-associated fold).
                let kids: Vec<&Json> = match v.get("arguments") {
                    Some(Json::Arr(arr)) => arr.iter().collect(),
                    _ => vec![
                        field2(v, "left", "argument1", ctx)?,
                        field2(v, "right", "argument2", ctx)?,
                    ],
                };
                self.fold_bin(BinOp::Min, &kids, ctx)
            }
            "minecraft:max" => {
                // dual schema: 26.3 left/right, 1.21.8 argument1/argument2,
                // plus the n-ary "arguments" array (left-associated fold).
                let kids: Vec<&Json> = match v.get("arguments") {
                    Some(Json::Arr(arr)) => arr.iter().collect(),
                    _ => vec![
                        field2(v, "left", "argument1", ctx)?,
                        field2(v, "right", "argument2", ctx)?,
                    ],
                };
                self.fold_bin(BinOp::Max, &kids, ctx)
            }
            "minecraft:sub" => {
                let l = self.compile_value(req_field(v, "left", ctx)?, ctx)?;
                let r = self.compile_value(req_field(v, "right", ctx)?, ctx)?;
                Ok(self.combine(BinOp::Sub, l, r))
            }
            "minecraft:div" => {
                let l = self.compile_value(req_field(v, "left", ctx)?, ctx)?;
                let r = self.compile_value(req_field(v, "right", ctx)?, ctx)?;
                Ok(self.combine(BinOp::Div, l, r))
            }
            "minecraft:pow" => {
                let base = self.compile_value(req_field(v, "base", ctx)?, ctx)?;
                let exp = self.compile_value(req_field(v, "exponent", ctx)?, ctx)?;
                match (&*base, &*exp) {
                    (DfSam263::Constant(b), _) => {
                        Ok(sam(DfSam263::PowConstBase { base: *b as f64, exp }))
                    }
                    (_, DfSam263::Constant(e)) => {
                        Ok(sam(DfSam263::PowConstExp { a: base, exp: *e as f64 }))
                    }
                    _ => Ok(sam(DfSam263::Pow { a: base, b: exp })),
                }
            }
            "minecraft:lerp" => {
                let alpha = self.compile_value(req_field(v, "alpha", ctx)?, ctx)?;
                let first = self.compile_value(req_field(v, "first", ctx)?, ctx)?;
                let second = self.compile_value(req_field(v, "second", ctx)?, ctx)?;
                match (&*first, &*second) {
                    (DfSam263::Constant(a), _) => Ok(sam(DfSam263::LerpConstFirst {
                        alpha,
                        first: *a,
                        second,
                    })),
                    (_, DfSam263::Constant(b)) => Ok(sam(DfSam263::LerpConstSecond {
                        alpha,
                        first,
                        second: *b,
                    })),
                    _ => Ok(sam(DfSam263::Lerp {
                        alpha,
                        first,
                        second,
                    })),
                }
            }
            "minecraft:range_choice" => {
                let a = self.compile_value(req_field(v, "input", ctx)?, ctx)?;
                let min = req_num(v, "min_inclusive", ctx)? as f32;
                let max = req_num(v, "max_exclusive", ctx)? as f32;
                let in_range = self.compile_value(req_field(v, "when_in_range", ctx)?, ctx)?;
                let out_of_range = self.compile_value(req_field(v, "when_out_of_range", ctx)?, ctx)?;
                match (&*in_range, &*out_of_range) {
                    (DfSam263::Constant(i), DfSam263::Constant(o)) => {
                        Ok(sam(DfSam263::RangeChoiceConst {
                            a,
                            min,
                            max,
                            in_v: *i,
                            out_v: *o,
                        }))
                    }
                    _ => Ok(sam(DfSam263::RangeChoice {
                        a,
                        min,
                        max,
                        in_range,
                        out_of_range,
                    })),
                }
            }
            "minecraft:y_clamped_gradient" => {
                // 1.21.8 YClampedGradient -> the 26.3 Gradient node
                // (clamp tiling, axis Y); algebraically identical.
                let from_y = req_num(v, "from_y", ctx)? as i32;
                let to_y = req_num(v, "to_y", ctx)? as i32;
                let from_value = req_num(v, "from_value", ctx)? as f32;
                let to_value = req_num(v, "to_value", ctx)? as f32;
                let factor = if to_y != from_y {
                    ((to_value - from_value) / (to_y - from_y) as f32) as f32
                } else {
                    0.0
                };
                Ok(sam(DfSam263::Gradient {
                    axis: Axis::Y,
                    tiling: Tiling::ClampToEdge,
                    from_coord: from_y,
                    aux: to_y,
                    from_value,
                    factor,
                }))
            }
            "minecraft:gradient" => {
                // 26.3 typed gradient: axis "x"|"y"|"z", tiling optional.
                let axis = match req_field(v, "axis", ctx)?.as_str() {
                    Some("x") => Axis::X,
                    Some("z") => Axis::Z,
                    _ => Axis::Y,
                };
                let tiling = match v.get("tiling").and_then(|t| t.as_str()) {
                    Some("repeat") => Tiling::Repeat,
                    Some("mirrored") => Tiling::MirroredRepeat,
                    _ => Tiling::ClampToEdge,
                };
                let from_coord = req_num(v, "from_coordinate", ctx)? as i32;
                let to_coord = req_num(v, "to_coordinate", ctx)? as i32;
                let from_value = req_num(v, "from_value", ctx)? as f32;
                let to_value = req_num(v, "to_value", ctx)? as f32;
                let factor = if to_coord != from_coord {
                    (to_value - from_value) / (to_coord - from_coord) as f32
                } else {
                    0.0
                };
                Ok(sam(DfSam263::Gradient {
                    axis,
                    tiling,
                    from_coord,
                    aux: to_coord,
                    from_value,
                    factor,
                }))
            }
            "minecraft:flat_cache" => {
                let a = self.compile_value(field2(v, "input", "argument", ctx)?, ctx)?;
                Ok(sam(DfSam263::FlatCache { a }))
            }
            "minecraft:cache_2d" => {
                // 1.21.8 Cache2D = sample the subtree at y == 0.
                let a = self.compile_value(field2(v, "input", "argument", ctx)?, ctx)?;
                Ok(sam(DfSam263::SliceY { a, y: 0 }))
            }
            "minecraft:cache_once" | "minecraft:cache" | "minecraft:cache_all_in_cell" => {
                let a = self.compile_value(field2(v, "input", "argument", ctx)?, ctx)?;
                Ok(self.cache(a))
            }
            "minecraft:interpolated" => {
                // 26.3 {cell_size_xz, cell_size_y, input} / 1.21.8 {argument}
                let a = self.compile_value(field2(v, "input", "argument", ctx)?, ctx)?;
                let cxz = v
                    .get("cell_size_xz")
                    .and_then(|x| x.as_i32())
                    .unwrap_or(4);
                let cy = v
                    .get("cell_size_y")
                    .and_then(|x| x.as_i32())
                    .unwrap_or(8);
                Ok(sam(DfSam263::Interpolated {
                    a,
                    cell_xz: cxz,
                    cell_y: cy,
                    inv_xz: 1.0 / cxz as f32,
                    inv_y: 1.0 / cy as f32,
                }))
            }
            "minecraft:old_blended_noise" => {
                let xz_scale = v.get("xz_scale").and_then(|x| x.as_f64()).unwrap_or(1.0);
                let y_scale = v.get("y_scale").and_then(|x| x.as_f64()).unwrap_or(1.0);
                let xz_factor = v.get("xz_factor").and_then(|x| x.as_f64()).unwrap_or(1.0);
                let y_factor = v.get("y_factor").and_then(|x| x.as_f64()).unwrap_or(1.0);
                let smear = v
                    .get("smear_scale_multiplier")
                    .and_then(|x| x.as_f64())
                    .unwrap_or(1.0);
                let (min_stack, max_stack, main, xz_mult, y_mult, mxz_div, my_div) =
                    self.factory.blended(xz_scale, y_scale, xz_factor, y_factor, smear);
                Ok(sam(DfSam263::Blended {
                    min_stack,
                    max_stack,
                    main_stack: main,
                    xz_multiplier: xz_mult,
                    y_multiplier: y_mult,
                    main_xz_div: mxz_div,
                    main_y_div: my_div,
                }))
            }
            "minecraft:spline" => {
                let inner = req_field(v, "spline", ctx)?;
                let mut slot = 0usize;
                let root = self.compile_spline_payload(inner, ctx, &mut slot)?;
                Ok(self.spline_from_root(root, slot))
            }
            "minecraft:weird_scaled_sampler" => {
                let noise = self.noise(req_field(v, "noise", ctx)?.as_str().ok_or_else(|| {
                    format!("{ctx}: noise ref is not a string")
                })?)?;
                let type_2 = match req_field(v, "rarity_value_mapper", ctx)?.as_str() {
                    Some("type_2") => true,
                    Some("type_1") => false,
                    other => return err(format!("{ctx}: unknown rarity mapper {other:?}")),
                };
                let a = self.compile_value(field2(v, "input", "input", ctx)?, ctx)?;
                Ok(sam(DfSam263::WeirdScaled { noise, type_2, a }))
            }
            "minecraft:find_top_surface" => {
                let density = self.compile_value(field2(v, "density", "density", ctx)?, ctx)?;
                let upper_bound = self.compile_value(req_field(v, "upper_bound", ctx)?, ctx)?;
                let lower_bound = req_num(v, "lower_bound", ctx)? as i32;
                let cell_height = req_num(v, "cell_height", ctx)? as i32;
                Ok(sam(DfSam263::FindTopSurface {
                    density,
                    upper_bound,
                    lower_bound,
                    cell_height,
                }))
            }
            "minecraft:interval_select" => {
                let a = self.compile_value(field2(v, "input", "input", ctx)?, ctx)?;
                let thresholds: Vec<f32> = req_field(v, "thresholds", ctx)?
                    .as_arr()
                    .ok_or_else(|| format!("{ctx}: thresholds not an array"))?
                    .iter()
                    .filter_map(|x| x.as_f64())
                    .map(|x| x as f32)
                    .collect();
                let funcs = req_field(v, "functions", ctx)?
                    .as_arr()
                    .ok_or_else(|| format!("{ctx}: functions not an array"))?;
                let mut branches = Vec::with_capacity(funcs.len());
                for f in funcs {
                    branches.push(self.compile_value(f, ctx)?);
                }
                Ok(sam(DfSam263::IntervalSelect {
                    a,
                    thresholds,
                    branches,
                }))
            }
            "minecraft:end_outer_islands" => {
                err("end_outer_islands not reachable from the overworld pack router".into())
            }
            "minecraft:distance_to_point" => {
                err("distance_to_point not supported in the pack router".into())
            }
            "minecraft:slice" => {
                // 26.3 typed slice: axis + coordinate (+tiling — clamp only
                // appears in vanilla trees; the fixed-coord slice ignores it
                // when the coordinate is inside the volume).
                let axis = match req_field(v, "axis", ctx)?.as_str() {
                    Some("x") => Axis::X,
                    Some("z") => Axis::Z,
                    _ => Axis::Y,
                };
                let a = self.compile_value(field2(v, "input", "argument", ctx)?, ctx)?;
                let coord = req_num(v, "coordinate", ctx)? as i32;
                Ok(match axis {
                    Axis::X => sam(DfSam263::SliceX { a, x: coord }),
                    Axis::Y => sam(DfSam263::SliceY { a, y: coord }),
                    Axis::Z => sam(DfSam263::SliceZ { a, z: coord }),
                })
            }
            "minecraft:round" | "minecraft:floor" | "minecraft:ceil" => {
                // 1.21.8 simple round -> the engine's RoundInt (the 26.3
                // Round{ty,a,mul} is the quantized vanilla-26.3 form).
                let a = self.compile_value(req_field(v, "input", ctx)?, ctx)?;
                let t = match ty {
                    "minecraft:round" => crate::df263::RoundType::Round,
                    "minecraft:floor" => crate::df263::RoundType::Floor,
                    _ => crate::df263::RoundType::Ceil,
                };
                Ok(sam(DfSam263::RoundInt { ty: t, a }))
            }
            other => err(format!("unknown density type: {other}")),
        }
    }

    fn unary(&mut self, v: &Json, op: UnOp, ctx: &str) -> Result<SamRef, String> {
        let a = self.compile_value(req_field(v, "argument", ctx)?, ctx)?;
        Ok(sam(DfSam263::Unary { op, a }))
    }

    /// Dual-schema unary: 26.3 "input" / 1.21.8 "argument".
    fn unary2(&mut self, v: &Json, op: UnOp, ctx: &str) -> Result<SamRef, String> {
        let a = self.compile_value(field2(v, "input", "argument", ctx)?, ctx)?;
        Ok(sam(DfSam263::Unary { op, a }))
    }
}

use crate::n263::NormalNoise263;

// ---------------------------------------------------------------- router

/// The winning noise_settings id (the plugin's merge order guarantees at
/// most one data/<ns>/dimension/overworld.json generator override; the
/// default "minecraft:overworld" matches the live pipeline).
pub fn resolve_noise_settings_id(assets: &Assets) -> String {
    assets.resolve_noise_settings()
}

/// Build the pack-exact router: final_density + aquifer noises + climate six.
pub fn build_pack_router(seed: i64, assets: &Assets) -> Result<PackRouter263, String> {
    let ns_id = resolve_noise_settings_id(assets);
    let (ns, short) = ns_id
        .split_once(':')
        .ok_or_else(|| format!("bad noise_settings id {ns_id}"))?;
    let path = format!("{ns}/worldgen/noise_settings/{short}.json");
    let bytes = assets
        .get(&path)
        .ok_or_else(|| format!("noise_settings missing: {ns_id}"))?;
    let text = std::str::from_utf8(bytes).map_err(|e| format!("{path}: utf8 {e}"))?;
    let j = parse(text).map_err(|e| format!("{path}: json {e}"))?;
    let router = j
        .get("noise_router")
        .ok_or_else(|| format!("{path}: missing noise_router"))?;

    let mut c = PackCompiler::new(seed, assets);

    let final_density_ref = router
        .get("final_density")
        .and_then(|v| v.as_str())
        .ok_or_else(|| format!("{path}: final_density not a ref"))?;
    let final_density = c.df(final_density_ref)?;
    let initial_density = match router.get("initial_density_without_jaggedness").and_then(|v| v.as_str()) {
        Some(id) => c.df(id)?,
        None => return err(format!("{path}: router has no initial_density_without_jaggedness")),
    };

    // aquifer: barrier/floodedness/spread/lava from the old-schema router
    // slots; exclusion/surface_level are 26.3-only fields (absent in pack
    // files) — exclusion/surface handled by the caller (Gen263::new_pack).
    let aquifer = PackAquifer263 {
        barrier: c.df(router.get("barrier").and_then(|v| v.as_str()).ok_or_else(|| format!("{path}: router has no barrier"))?)?,
        floodedness: c.df(router.get("fluid_level_floodedness").and_then(|v| v.as_str()).ok_or_else(|| format!("{path}: router has no fluid_level_floodedness"))?)?,
        spread: c.df(router.get("fluid_level_spread").and_then(|v| v.as_str()).ok_or_else(|| format!("{path}: router has no fluid_level_spread"))?)?,
        lava: c.df(router.get("lava").and_then(|v| v.as_str()).ok_or_else(|| format!("{path}: router has no lava"))?)?,
        exclusion: match router.get("exclusion") {
            Some(Json::Str(id)) => Some(c.df(id)?),
            _ => None,
        },
        surface_level: match router
            .get("chunk_surface_level")
            .or_else(|| router.get("preliminary_surface_level"))
        {
            Some(Json::Str(id)) => Some(c.df(id)?),
            _ => None,
        },
    };

    let mut climate: Vec<SamRef> = Vec::with_capacity(6);
    for k in [
        "temperature",
        "vegetation",
        "continents",
        "erosion",
        "depth",
        "ridges",
    ] {
        let id = router
            .get(k)
            .and_then(|v| v.as_str())
            .ok_or_else(|| format!("{path}: router has no {k}"))?;
        climate.push(c.df(id)?);
    }
    let climate: [SamRef; 6] = [
        climate.remove(0),
        climate.remove(0),
        climate.remove(0),
        climate.remove(0),
        climate.remove(0),
        climate.remove(0),
    ];

    Ok(PackRouter263 {
        final_density,
        initial_density,
        aquifer,
        climate,
    })
}

/// Stats for the boot log / parity notes.
pub struct PackRouterStats {
    pub dfs: usize,
    pub noises: usize,
    pub caches: usize,
}

impl PackCompiler<'_> {
    pub fn stats(&self) -> PackRouterStats {
        PackRouterStats {
            dfs: self.dfs.len(),
            noises: self.noises.len(),
            caches: self.next_cache as usize,
        }
    }
}
