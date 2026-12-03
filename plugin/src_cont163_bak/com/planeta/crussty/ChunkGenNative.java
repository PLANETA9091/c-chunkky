package com.planeta.crussty;

/**
 * JNI bridge to the native chunk generator (libcrussty_chunkgen.so).
 * ABI contract (see native/src/ffi.rs):
 *   newCtx(seed, minY, height, seaLevel) -> ctx pointer (0 on failure)
 *   freeCtx(ctx)
 *   fill(ctx, chunkX, chunkZ, short[16*16*height]) — zero-copy write into out[],
 *   layout idx = (y - minY)*256 + z*16 + x, u16 block ids per block_registry.txt.
 *   fillMarked(ctx, cx, cz, short[] out, long[] marks) -> int — fill + packed
 *   BlockPos list of aquifer fluid-update marks (vanilla
 *   shouldScheduleFluidUpdate positions whose written block holds a fluid);
 *   returns the count. The plugin feeds these into ProtoChunk
 *   markPosForPostprocessing so Paper runs the exact vanilla fluid ticks
 *   (flowing water, obsidian, bubble columns) after chunk conversion.
 */
public final class ChunkGenNative {
    static {
        // CRUSSTY module mode first: the module's cplugin_init writes
        // plugins/CrusstyGen.crussty-native (absolute path of the module .so,
        // which carries BOTH cplugin_init and every JNI native). System.load
        // binds the library to THIS class's loader — no java.library.path.
        // Standalone harness/probe runs (no marker) keep the classic
        // System.loadLibrary via -Djava.library.path.
        Throwable first = null;
        String marker = null;
        try {
            marker = moduleNativePath();
        } catch (Throwable ignored) {
        }
        boolean loaded = false;
        if (marker != null) {
            try {
                System.load(marker);
                loaded = true;
                System.err.println("[CrusstyGen] natives bound via CRUSSTY module: " + marker);
            } catch (Throwable t) {
                first = t;
            }
        }
        if (!loaded) {
            try {
                System.loadLibrary("crussty_chunkgen");
            } catch (Throwable t) {
                if (first != null) t.addSuppressed(first);
                throw t;
            }
        }
    }

    /** Marker file next to this plugin jar -> absolute path of the module
     *  .so (written by the CRUSSTY module bootstrap at boot). Null when
     *  absent — standalone deployment. */
    private static String moduleNativePath() {
        try {
            var cs = ChunkGenNative.class.getProtectionDomain().getCodeSource();
            if (cs == null || cs.getLocation() == null) return null;
            var jar = java.nio.file.Path.of(cs.getLocation().toURI());
            var marker = jar.getParent() == null ? null
                    : jar.getParent().resolve("CrusstyGen.crussty-native");
            if (marker != null && java.nio.file.Files.isRegularFile(marker)) {
                String p = java.nio.file.Files.readString(marker).trim();
                return p.isEmpty() ? null : p;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static native long newCtx(long seed, int minY, int height, int seaLevel);

    /**
     * newCtxAssets(seed, seaLevel, paths, blobs) -> ctx id (0 on parse
     * failure). Builds the worldgen registry from world-datapack asset
     * overrides: paths are repo-relative "<ns>/worldgen/..." (the leading
     * "data/" of datapack entries is stripped by the caller), later entries
     * must already be merged (last write wins by the caller). On 0 the caller
     * falls back to newCtx (embedded vanilla).
     */
    public static native long newCtxAssets(long seed, int seaLevel, String[] paths, byte[][] blobs);

    public static native void freeCtx(long ctx);

    public static native void fill(long ctx, int chunkX, int chunkZ, short[] out);

    /**
     * ctxBiomeNames(ctx) -> String[] — deduplicated biome names of the native
     * multi_noise source (stable index order used by fillBiomes), or null
     * when the ctx has no native biome source (embedded-vanilla worldgen).
     */
    public static native String[] ctxBiomeNames(long ctx);

    /**
     * fillBiomes(ctx, cx, cz, out) -> int — writes the chunk's biome quart
     * indexes (indexes into the ctxBiomeNames table, NOT registry ids) in
     * the vanilla fillBiomesFromNoise order: out[s*64 + x*16 + y*4 + z],
     * sections ascending (height/16 sections x 4x4x4 quarts). Returns the
     * count written, or -1 when the ctx has no native biome source.
     */
    public static native int fillBiomes(long ctx, int cx, int cz, int[] out);

    /**
     * biome263Probe(ctx, qx, qy, qz, out) -> 0 on success — writes 7 longs:
     * the six climate fields (vanilla Climate.TargetPoint quantized space)
     * + the native preset biome index, for ONE world quart, evaluated with
     * the naive per-point walk. Diagnostic-only (CRUS_BIOME_DEBUG); returns
     * -1 when the ctx has no 26.3 native biome state, -2 when the quart is
     * outside the world's quart range.
     */
    public static native int biome263Probe(long ctx, int qx, int qy, int qz, long[] out);

    /** surfaceStates(ctx) -> String[] — block state strings of the parsed
     *  surface rule tree (first-appearance order), or null when the ctx has
     *  no native surface engine. */
    public static native String[] surfaceStates(long ctx);

    /** surfaceSetIds(ctx, ids) -> 0 on success — assigns the JVM material id
     *  for every state string (append order = string order) and builds the
     *  native bandlands table. */
    public static native int surfaceSetIds(long ctx, short[] ids);

    /** surfaceSetTemps(ctx, temps, frozen) -> 0 on success — per native
     *  biome index: base temperature + FROZEN modifier flag. */
    public static native int surfaceSetTemps(long ctx, float[] temps, boolean[] frozen);

    // ------------------------------------------------------------------
    // Stage F1 — native feature decoration engine (see features_jni.rs).
    // Protocol: decoStates/decoPlan at world load; per chunk decoDecoSeed
    // once + decoChunkPlan for the (step, index) runs; per run decoRunFeature
    // with DecoLevelBridge upcalls, ops written with setBlock(pos, state, 2).
    // ------------------------------------------------------------------

    /** decoStates(ctx) -> String[] — distinct state strings of the decoded
     *  feature registry (ops reference them by index), or null when the ctx
     *  has no native deco engine. */
    public static native String[] decoStates(long ctx);

    /** decoPlan(ctx) -> String[][] — featuresPerStep in FeatureSorter order
     *  (index within a step = the vanilla per-step feature seed index i3). */
    public static native String[][] decoPlan(long ctx);

    /** decoChunkPlan(ctx, regionBiomes, out) -> int runs — union of the
     *  region biomes' features mapped to (step, index) runs, sorted per
     *  step. out[2k] = step, out[2k+1] = index. Returns -1 when out is too
     *  small (size it to sum(plan[step].length) * 2 + 16). */
    public static native int decoChunkPlan(long ctx, String[] regionBiomes, int[] out);

    /** decoRunFeature(ctx, decoSeed, paperSeed, originX, originY, originZ,
     *  maxY, step, gid, bridge, ops) -> int opCount. Expands one placed
     *  feature with the exact vanilla seeding (paperSeed -1 = no Paper
     *  featureSeeds override). ops[5k..+5] = xRel, yAbs, zRel, stateIdx,
     *  flags (bit0 schedule_tick, bit1 rotated + axis in bits 2-3). Level
     *  queries upcall into the bridge object (DecoDriver). */
    public static native int decoRunFeature(long ctx, long decoSeed, long paperSeed,
            int originX, int originY, int originZ, int maxY, int step, int gid,
            Object bridge, int[] ops);

    /**
     * decoRunBatch(ctx, decoSeed, paperSeed, originX, originY, originZ, maxY,
     * runs, nRuns, startRun, bridge, ops, perRun, meta) -> int opsWritten.
     *
     * S1 sub-batch (cont139 H4; kill-switch CRUS_S1_SUBBATCH=1 in DecoDriver
     * decides whether this entry is called at all — default OFF runs the
     * per-feature decoRunFeature protocol): expands CONSECUTIVE (step, gid)
     * runs of the chunk plan in ONE JNI crossing with the exact per-feature
     * protocol, writing all ops into `ops` (6 i32 per op, same layout).
     * Stops at flush boundaries, reported in meta:
     *   meta[0] = completedRuns (runs whose ops are in ops this call),
     *   meta[1] = boundary kind: 0 END, 1 DELEGATE (run startRun+completed is
     *             a vanilla delegate — Java applies the batch, runs
     *             delegateVanilla + decoDelegateMark, resumes at +1),
     *             2 FREEZE (run startRun+completed is freeze_top_layer with
     *             ops pending — apply the batch; the feature runs at the next
     *             call start so its live-region upcalls see the flushed
     *             region), 3 FULL (ops buffer would overflow — the staged ops
     *             carry over native-side and drain first on the next call).
     *   meta[2] = opsWritten (== return value when >= 0; valid prefix on -2).
     * perRun[k] = ops of run startRun+k for the completed runs.
     * Return: opsWritten >= 0; -1 = ctx/env failure (caller falls back to the
     * per-feature protocol for the remaining runs); -2 = a feature PANICKED
     * mid-batch (meta[0]/meta[2] carry the valid prefix; caller applies it,
     * skips the panicked run and continues).
     */
    public static native int decoRunBatch(long ctx, long decoSeed, long paperSeed,
            int originX, int originY, int originZ, int maxY,
            int[] runs, int nRuns, int startRun,
            Object bridge, int[] ops, int[] perRun, int[] meta);

    /** decoDecoSeed(levelSeed, originX, originZ) -> long — the vanilla chunk
     *  decoration seed `l` (setDecorationSeed; every feature re-seeds from it). */
    public static native long decoDecoSeed(long levelSeed, int originX, int originZ);

    /** decoChunkBegin(ctx, cx, cz, minSectionY) — reset the chunk-scoped
     *  feature-write overlay + lazy 3x3 section snapshot before the feature
     *  loop. Must precede the decoRunFeature calls of this chunk on the same
     *  ctx (the populate threads hold exclusive ctx locks). */
    public static native void decoChunkBegin(long ctx, int cx, int cz, int minSectionY,
            long biomeZoomSeed);

    /** decoOpsDropped(ctx, coords, count) — ops the Java apply loop DROPPED
     *  (postproc marks, unparseable states, out-of-range sections): remove
     *  their pending-overlay entries so the chunk overlay stays exact. */
    public static native void decoOpsDropped(long ctx, int[] coords, int count);

    /** decoDelegateMark(ctx) — a vanilla delegate feature ran and wrote via
     *  the region directly; bumps the snapshot epoch (stale sections reload)
     *  AND drops the cached WG heightmaps (the region maps moved — re-handshake). */
    public static native void decoDelegateMark(long ctx);

    /** decoSetFlags(ctx, flags) — one byte per decoStates entry
     *  (bit0=isAir, bit1=blocksMotion). Feeds the native WG heightmap
     *  update-on-write (vanilla Heightmap.update bookkeeping on buffered ops). */
    public static native void decoSetFlags(long ctx, byte[] flags);

    /** decoBiomeFeaturesFull(ctx, biomeNames, joinedRefs) — the FULL pack
     *  biome -> placed-refs union (BiomeFilter native path). joinedRefs[i]
     *  is \u0001-separated. Must run after decoStates/decoPlan at world load. */
    public static native void decoBiomeFeaturesFull(long ctx, String[] biomeNames, String[] joinedRefs);

    /**
     * oreRunConfigured(ctx, rngLo, rngHi, cornerX, minY, cornerZ, maxY,
     * featX, featY, featZ, configured, bridge, out) -> int ops.
     *
     * cont-99 front 3 (deco=0 ore takeover): the vanilla decorate loop runs
     * in Java; placement modifiers already consumed their draws from the
     * shared WorldgenRandom by the time OreFeature.place() fires on the
     * swapped CrusstyOreFeature. This entry expands ONLY the configured
     * feature graph at the absolute origin, continuing the Java RNG stream
     * from the RAW Xoroshiro128PlusPlus engine state (seedLo/seedHi of the
     * engine object read by reflection at place() entry).
     *
     * (cornerX, cornerZ) = chunk origin block coords (ops-rel base, same as
     * decoRunFeature's origin); (featX..Z) = absolute
     * FeaturePlaceContext.origin().
     *
     * Return: n >= 0 = ops written (6 i32 each, relative x/z + abs y);
     * -1 = ctx/bridge/env failure (Java falls back — the Java RNG is
     * untouched on every non-success return, so the fallback is bit-exact);
     * -3 = configured name absent from the native registry (decode gap —
     * Java falls back to super.place()).
     */
    public static native int oreRunConfigured(long ctx, long rngLo, long rngHi,
            int cornerX, int minY, int cornerZ, int maxY,
            int featX, int featY, int featZ, String configured,
            Object bridge, int[] out);

    public static native int fillMarked(long ctx, int chunkX, int chunkZ, short[] out, long[] marks);

    /** carverSetEnabled(ctx, enabled) — flips the native carve-in-fill gate.
     *  ctx = 0: the GLOBAL gate (all current + future ctxs); ctx > 0: that
     *  ctx's CarverState only. The tail fires when either source is on. */
    public static native void carverSetEnabled(long ctx, boolean enabled);

    /**
     * fillBeard(ctx, cx, cz, short[] out, long[] marks, int[] beard) -> int.
     * Atomic set_beard + fillMarked: `beard` is the plugin-serialized vanilla
     * Beardifier list for THIS chunk:
     * [nPieces, (minX,minY,minZ,maxX,maxY,maxZ,adj,delta)*, nJunctions, (x,y,z)*].
     * Pass [0,0] for no structures (must never be null — the ctx pool reuses
     * generators and a stale beard would leak into the next chunk).
     */
    public static native int fillBeard(long ctx, int chunkX, int chunkZ, short[] out, long[] marks, int[] beard);

    /**
     * fillBatch(ctx, coords, outFlat, marksFlat, counts, threads) -> int —
     * cont-159 DIRECT-PREFETCH batch lane: fills n = coords.length/2 chunks
     * back-to-back in ONE JNI call, each with the exact fillBeard(EMPTY-beard)
     * semantics (fill + surface tail + carve tail + fluid marks drain).
     * outFlat = n × 98304 shorts; marksFlat = concatenated per-chunk mark
     * runs; counts = n mark counts. `threads` forces the legacy-engine slice
     * threading for the batch (2 = parallel lane) and is restored after.
     * The caller must hold the ctx's pool lock across the call (same
     * serialization contract as fillBeard).
     */
    public static native int fillBatch(long ctx, int[] coords, short[] outFlat, long[] marksFlat, int[] counts, int threads);

    /**
     * baseHeight(ctx, x, z, mode) -> int — native replica of vanilla
     * NoiseBasedChunkGenerator.getBaseHeight (iterateNoiseColumn, 1-cell
     * NoiseChunk walk, always beard-less). mode 0 = WORLD_SURFACE_WG /
     * WORLD_SURFACE (stop at the first non-air state), mode 1 =
     * OCEAN_FLOOR_WG / OCEAN_FLOOR (stop at the first blocksMotion state).
     * Returns Integer.MIN_VALUE when the ctx is unknown or the walk failed —
     * the caller must fall back to the NMS delegate (vanilla) path.
     */
    public static native int baseHeight(long ctx, int x, int z, int mode);

    /** Global per-fill phase snapshot from the native (JNI diagnostics). */
    public static native String profStatsGlobal();

    /** 26.3 per-kind fill profile (fill263bench format, per-fill means). */
    public static native String fill263Prof();

    /** Zeroes the 26.3 fill profile counters and re-arm the env gate. */
    public static native void fill263ProfReset();

    /** cont-162: zeroes the JNI fill-phase prof (fills/wall/slice/material/
     *  select/par/col counters) — crusgenstats reset calls this so the honest
     *  window's jni_prof line reflects ONLY the window, not boot-to-now. */
    public static native void resetJniProf();

    // ------------------------------------------------------------------
    // Native carvers 26.3 (CRUS_NATIVE_CARVERS=1). Protocol: Java packs the
    // 24 sections (bits[24] + rawOff[24] + palOff[24], concatenated BitStorage
    // raw longs + palette id tables with unknown states collapsed to stone),
    // native runs the carver mask + aquifer apply and stashes the changed
    // cells (idx<<16|newId: 0 air, 3 water, 17 lava) + fluid-update marks.
    // ------------------------------------------------------------------

    /** carve(ctx, cx, cz, seed, meta72, raw, pal) -> int opCount (MIN_VALUE on failure). */
    public static native int carve(long ctx, int cx, int cz, long seed,
                                   int[] meta, long[] raw, short[] pal);

    /** carveOps(ctx, ops) -> int — the changed-cell ops of the last carve. */
    public static native int carveOps(long ctx, long[] ops);

    /** carveMarks(ctx, marks) -> int — the fluid-update marks of the last carve. */
    public static native int carveMarks(long ctx, long[] marks);

    /**
     * cont-143 carver fuse: carve + op/marks fetch in ONE native call.
     * Returns (opsLen &lt;&lt; 12) | marksLen, or MIN_VALUE when native declined.
     * Byte-identical transport to carve()+carveOps()+carveMarks().
     * With allowUniform (cont-149) the native folds post-carve UNIFORM
     * sections into one negative marker op each (i64::MIN | section << 24 |
     * id) — applied by the JVM via the section data swap (carveSwapUniform)
     * instead of up to 4096 per-cell ops.
     */
    public static native int carveApply(long ctx, int cx, int cz, long seed,
                                        int[] meta, long[] raw, short[] pal,
                                        long[] ops, long[] marks,
                                        boolean allowUniform);

    private ChunkGenNative() {
    }
}
