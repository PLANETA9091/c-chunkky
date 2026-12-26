package com.planeta.crussty;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.Holder.Reference;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.BitStorage;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainer.Data;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.GenerationStep.Decoration;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.bukkit.World;
import org.bukkit.craftbukkit.generator.CraftLimitedRegion;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;
import sun.misc.Unsafe;

public final class DecoDriver extends BlockPopulator {
   private static volatile String[] STATES;
   private static volatile BlockState[] STATE_FAST;
   private static volatile String[][] PLAN;
   private static volatile Map<String, Set<String>> BIOME_FEATURES;
   private static volatile Set<String> POSSIBLE_BIOMES;
   private static final Map<String, BlockState> STATE_CACHE = new HashMap<>();
   private static volatile boolean ACTIVE = false;
   private static final Types[] TYPES = new Types[]{
      Types.WORLD_SURFACE_WG, Types.WORLD_SURFACE, Types.OCEAN_FLOOR_WG, Types.OCEAN_FLOOR, Types.MOTION_BLOCKING, Types.MOTION_BLOCKING_NO_LEAVES
   };
   private static final Direction[] DIRS = new Direction[6];
   private static final Axis[] AXES = new Axis[]{Axis.X, Axis.Y, Axis.Z};
   // cont-214c: native SNAP_POOL gate (CRUS_SNAP_POOL=1) — the cross-batch
   // parsed-section reuse. The take/clear hooks below are no-ops unless the
   // gate is on (the native side re-checks; this flag just skips the JNI).
   private static final boolean SNAP_POOL_ON = "1".equals(System.getenv("CRUS_SNAP_POOL"));
   private static final Logger LOG;
   private static final ThreadLocal<int[]> OPS_BUF;
   private static final ThreadLocal<int[]> DROP_BUF;
   private static final ThreadLocal<int[]> RUNS_BUF;
   private static final ThreadLocal<int[]> PER_RUN_BUF;
   private static final ThreadLocal<int[]> META_BUF;
   private static final boolean S1_SUBBATCH;
   private static volatile boolean S1_BATCH_BROKEN;
   private static final ConcurrentHashMap<String, Reference<PlacedFeature>> DELEGATE_HOLDER;
   private static final Set<String> DELEGATE_MISSING;
   private static volatile int CACHE_MODE;
   private static final ConcurrentHashMap<Long, DecoDriver.CachedDeco> DECO_CACHE;
   private final World world;
   private final ThreadLocal<WorldGenRegion> REG = new ThreadLocal<>();
   private static volatile ChunkGenerator NMS_GEN;
   private static volatile DecoDriver ORE_BRIDGE;
   private static final int SKIP_RING;
   // cont-235 phase 2: pre-arm skip-rect pin gate (CoverStage.stagedRect
   // fallback in decoSkippable). Default ON — canon legs have zero pre-arm
   // deco populates (popdiag pre=0), the pin only fences the staging lane;
   // CRUS_POP_RECTPIN=0 restores the cont-234 behavior verbatim.
   private static final boolean RECTPIN =
      !"0".equals(System.getenv("CRUS_POP_RECTPIN") == null ? "1" : System.getenv("CRUS_POP_RECTPIN").trim());
   private static volatile boolean FIRST_LOGGED;
   private static volatile boolean FLAGS_SENT;
   private static volatile Map<Integer, List<Structure>> STRUCT_BY_STEP;
   // cont-181: structures fast-fail — CRUS_STRUCT_FF: 0=off (vanilla path),
   // 1=skip calls whose FIRST level access provably throws with zero blocks
   // placed (position arithmetic), 2=verify (decide + run the real call and
   // compare). The skip condition mirrors vanilla's: MineshaftPiece subclasses
   // open postProcess with isInInvalidLocation (bytecode offset 0, all four
   // inner classes), whose first query is the biome at the clip-box center;
   // WorldGenRegion.getChunk throws unconditionally when the queried chunk's
   // chessboard distance exceeds the generating step's dependency ring.
   private static volatile int FF_MODE = initFFMode();
   private static volatile int FF_DEP_SIZE = -1;
   private static volatile boolean FF_TRIED;
   private static volatile java.lang.reflect.Field FF_F_STEP;
   private static volatile java.lang.reflect.Field FF_F_CACHE;

   private static int initFFMode() {
      String v = System.getenv("CRUS_STRUCT_FF");
      if (v == null || v.isBlank()) return 0;
      try { return Math.max(0, Math.min(2, Integer.parseInt(v.trim()))); } catch (Exception e) { return 0; }
   }

   // cont-199 STRUCT POOL (CRUS_STRUCT_POOL=N threads, 0 = off = the vanilla
   // synchronous position): the per-chunk vanilla structure placement
   // (391 real placeInChunk x ~4.5ms = 1.76 CPU-s/window) currently runs
   // INSIDE the deco lane flow, while the deco phase sits at ~1.48 of 2
   // cores (workers idle half a core). A small dedicated pool overlaps the
   // struct placement of chunk X with the plan phase (biome reads only) of
   // its own lane flow — the lane waits for struct completion BEFORE the
   // first feature batch, so the vanilla per-chunk order structures->
   // features is preserved bit-exact. The task body touches only
   // task-local state (WorldgenRandom, locals), shared-read statics
   // (STRUCT_BY_STEP — same latent init race as the existing 4-lane
   // regime) and DecoStats atomics. Parity by construction: same code,
   // same region, same ordering.
   private static final int STRUCT_POOL_N = initStructPool();
   private static final java.util.concurrent.ExecutorService STRUCT_POOL =
      STRUCT_POOL_N > 0 ? new java.util.concurrent.ThreadPoolExecutor(
         STRUCT_POOL_N, STRUCT_POOL_N, 30L, java.util.concurrent.TimeUnit.SECONDS,
         new java.util.concurrent.LinkedBlockingQueue<>(),
         r -> { Thread t = new Thread(r, "crus-struct"); t.setDaemon(true); t.setPriority(Thread.NORM_PRIORITY - 1); return t; })
      : null;

   private static int initStructPool() {
      String v = System.getenv("CRUS_STRUCT_POOL");
      if (v == null || v.isBlank()) return 0;
      try { return Math.max(0, Math.min(4, Integer.parseInt(v.trim()))); } catch (Exception e) { return 0; }
   }

   private static void ffInit() {
      if (FF_TRIED) return;
      FF_TRIED = true;
      try {
         FF_F_STEP = WorldGenRegion.class.getDeclaredField("generatingStep");
         FF_F_STEP.setAccessible(true);
      } catch (Throwable t) { FF_F_STEP = null; }
      try {
         FF_F_CACHE = WorldGenRegion.class.getDeclaredField("cache");
         FF_F_CACHE.setAccessible(true);
      } catch (Throwable t) { FF_F_CACHE = null; }
   }

   /** per-fill state for the fast-fail predicate: the region's generating
    *  step dependencies and its region cache (the region instance is per
    *  fill — the fields are read through cached reflective Field objects). */
   private record FfCtx(net.minecraft.world.level.chunk.status.ChunkDependencies deps,
                        net.minecraft.util.StaticCache2D<?> cache, int depSize) {
      static FfCtx of(WorldGenRegion reg) {
         ffInit();
         if (FF_F_STEP == null || FF_F_CACHE == null) return null;
         try {
            net.minecraft.world.level.chunk.status.ChunkStep step =
               (net.minecraft.world.level.chunk.status.ChunkStep) FF_F_STEP.get(reg);
            net.minecraft.world.level.chunk.status.ChunkDependencies deps = step.directDependencies();
            net.minecraft.util.StaticCache2D<?> cache = (net.minecraft.util.StaticCache2D<?>) FF_F_CACHE.get(reg);
            return new FfCtx(deps, cache, deps.size());
         } catch (Throwable t) {
            return null;
         }
      }
   }

   /** clip-box center chunk coords + distance — the FIRST level-access
    *  position of the first intersecting piece (isInInvalidLocation's biome
    *  center query; all four MineshaftPiece subclasses open postProcess with
    *  it at bytecode offset 0). Returns null when the call does not qualify. */
   private static int[] ffClipCenter(StructureStart start, BoundingBox write) {
      java.util.List<StructurePiece> pieces = start.getPieces();
      if (pieces == null || pieces.isEmpty()) return null;
      StructurePiece p0 = null;
      for (StructurePiece p : pieces) {
         if (p.getBoundingBox().intersects(write)) { p0 = p; break; }
      }
      if (p0 == null) return null;
      if (!p0.getClass().getName().startsWith("net.minecraft.world.level.levelgen.structure.structures.MineshaftPieces$")) return null;
      BoundingBox b = p0.getBoundingBox();
      int i = Math.max(b.minX() - 1, write.minX());
      int k = Math.min(b.maxX() + 1, write.maxX());
      int m = Math.max(b.minZ() - 1, write.minZ());
      int o = Math.min(b.maxZ() + 1, write.maxZ());
      if (k < i || o < m) return null;
      // vanilla integer division semantics (truncation toward zero) — /2, NOT >>1
      // BiomeManager.getBiome(int,int,int) SHIFTS the block position by -2
      // before the quart conversion (bytecode: isub 2, then ishr 2), so the
      // chunk the biome query actually lands in = ((center_block - 2) >> 4).
      int cx = (((i + k) / 2) - 2) >> 4;
      int cz = (((m + o) / 2) - 2) >> 4;
      return new int[]{cx, cz};
   }

   /** exact replica of WorldGenRegion.getChunk's decision for the biome
    *  query (status BIOMES): the step caps each chessboard ring at a maximum
    *  status (deps.get(dist)) — a BIOMES request above the ring cap throws
    *  unconditionally (the report proved it: "Maximum allowed status:
    *  structure_starts" at dist 2 with the chunk PRESENT). Pure arithmetic —
    *  no state read, no race window. */
   private static boolean ffWouldThrowFirstQuery(StructureStart start, BoundingBox write,
                                                 int centerX, int centerZ, FfCtx ff) {
      if (ff == null) return false;
      int[] cc = ffClipCenter(start, write);
      if (cc == null) return false;
      int dx = Math.abs(cc[0] - centerX);
      int dz = Math.abs(cc[1] - centerZ);
      int dist = Math.max(dx, dz);
      net.minecraft.world.level.chunk.status.ChunkStatus required =
         dist < ff.depSize() ? ff.deps().get(dist) : null;
      return required == null || !net.minecraft.world.level.chunk.status.ChunkStatus.BIOMES.isOrBefore(required);
   }
   private static volatile Map<Structure, String> STRUCT_NAMES;
   private final HashMap<Long, Set<String>> CHUNK_BIOMES = new HashMap<>();
   private final HashMap<Biome, String> BIOME_KEY_CACHE = new HashMap<>();
   private static final IdentityHashMap<Biome, Long> BIOME_CAPS;
   private static final boolean SURVIVE_HIST_ON;
   private static final Field F_STORAGE;
   private static final Field F_PALETTE;
   private static final Field F_BIOMES;
   private static final ConcurrentHashMap<BlockState, DecoDriver.StateMeta> STATE_META;
   private static final ConcurrentHashMap<BlockState, String> STATE_FULL;
   private static final ThreadLocal<ByteBuffer> RANGE_BUF;
   private static final Unsafe U;
   private static final long L_BASE;
   private static final long B_BASE;
   private static final ThreadLocal<ByteBuffer> SNAP_BUF;

   private static int cacheModeEnv() {
      try {
         String var0 = System.getenv("CRUS_DECO_CACHE");
         return var0 == null ? 0 : Integer.parseInt(var0.trim());
      } catch (Throwable var1) {
         return 0;
      }
   }

   public static String cacheControl(String var0) {
      if (var0 == null) {
         var0 = "stat";
      }

      String var1 = var0.split(" ", 2)[0];
      String var2 = var0.length() > var1.length() + 1 ? var0.substring(var1.length() + 1) : null;
      switch (var1) {
         case "off":
            CACHE_MODE = 0;
            break;
         case "record":
            CACHE_MODE = 1;
            break;
         case "replay":
            CACHE_MODE = 2;
            break;
         case "flush":
            DECO_CACHE.clear();
            break;
         case "save":
            if (var2 != null && !var2.isBlank()) {
               return cacheSave(var2);
            }

            return "save: path required";
         case "load":
            if (var2 != null && !var2.isBlank()) {
               return cacheLoad(var2);
            }

            return "load: path required";
      }

      int var3 = DECO_CACHE.size();
      long var8 = 0L;

      for (DecoDriver.CachedDeco var7 : DECO_CACHE.values()) {
         var8 += var7.opsTotal;
      }

      return "mode=" + CACHE_MODE + " chunks=" + var3 + " ops=" + var8;
   }

   public static String cacheSave(String var0) {
      try (DataOutputStream var1 = new DataOutputStream(new GZIPOutputStream(new FileOutputStream(var0), 65536))) {
         synchronized (DECO_CACHE) {
            var1.writeInt(1128547121);
            var1.writeInt(DECO_CACHE.size());

            for (Entry var4 : DECO_CACHE.entrySet()) {
               var1.writeLong((Long)var4.getKey());
               ArrayList var5 = ((DecoDriver.CachedDeco)var4.getValue()).timeline;
               var1.writeInt(var5.size());

               for (Object var7 : var5) {
                  if (var7 instanceof int[] var8) {
                     var1.writeByte(0);
                     var1.writeInt(var8.length / 6);

                     for (int var13 : var8) {
                        var1.writeInt(var13);
                     }
                  } else if (var7 instanceof DecoDriver.DelegRec var9) {
                     var1.writeByte(1);
                     var1.writeUTF(var9.name);
                     var1.writeInt(var9.step);
                     var1.writeInt(var9.gid);
                  }
               }
            }
         }
      } catch (Throwable var18) {
         return "save FAILED: " + var18;
      }

      return "saved " + DECO_CACHE.size() + " chunks -> " + var0;
   }

   public static String cacheLoad(String var0) {
      ConcurrentHashMap var1 = new ConcurrentHashMap();

      try {
         label65: {
            String var3;
            try (DataInputStream var2 = new DataInputStream(new GZIPInputStream(new FileInputStream(var0), 65536))) {
               if (var2.readInt() == 1128547121) {
                  int var17 = var2.readInt();
                  int var4 = 0;

                  while (true) {
                     if (var4 >= var17) {
                        break label65;
                     }

                     long var5 = var2.readLong();
                     DecoDriver.CachedDeco var7 = new DecoDriver.CachedDeco();
                     int var8 = var2.readInt();

                     for (int var9 = 0; var9 < var8; var9++) {
                        int var10 = var2.readUnsignedByte();
                        if (var10 == 0) {
                           int var11 = var2.readInt();
                           int[] var12 = new int[var11 * 6];

                           for (int var13 = 0; var13 < var12.length; var13++) {
                              var12[var13] = var2.readInt();
                           }

                           var7.timeline.add(var12);
                           var7.opsTotal += var11;
                        } else {
                           String var18 = var2.readUTF();
                           int var19 = var2.readInt();
                           int var20 = var2.readInt();
                           var7.timeline.add(new DecoDriver.DelegRec(var18, var19, var20));
                        }
                     }

                     var1.put(var5, var7);
                     var4++;
                  }
               }

               var3 = "load FAILED: bad magic";
            }

            return var3;
         }
      } catch (Throwable var16) {
         return "load FAILED: " + var16;
      }

      DECO_CACHE.clear();
      DECO_CACHE.putAll(var1);
      return "loaded " + var1.size() + " chunks <- " + var0;
   }

   public static String bootInit() {
      String var0 = System.getenv("CRUS_DECO_CACHE_FILE");
      String var1 = System.getenv("CRUS_DECO_CACHE");
      String var2 = "boot: file=" + (var0 == null ? "none" : var0) + " mode=" + (var1 == null ? "unset" : var1);
      if (var0 != null && !var0.isBlank()) {
         try {
            File var3 = new File(var0);
            if (var3.exists()) {
               var2 = var2 + " | " + cacheLoad(var0);
            } else {
               var2 = var2 + " | file missing (fresh record boot)";
            }
         } catch (Throwable var4) {
            var2 = var2 + " | load error " + var4;
         }
      }

      return var2;
   }

   private WorldGenRegion reg() {
      return this.REG.get();
   }

   // cont-212: native deco lane pool REG binding. The lanes run decoRunBatch
   // on their own attached threads; every bridge method reads this.reg() = the
   // REG ThreadLocal (cont-199 precedent: pool threads have no REG entry). The
   // lane upcalls laneBind(region) before its batch and laneUnbind() after.
   // One lane processes one chunk at a time (the ctx pool lock serializes each
   // chunk's deco pipeline), so the ThreadLocal never carries two regions.
   public void laneBind(Object region) {
      this.REG.set((WorldGenRegion)region);
   }

   public void laneUnbind() {
      this.REG.remove();
   }

   // cont-212: deco lane offload gate (parsed once; 0 = the direct
   // decoRunBatch call site, today's behavior). The value must match the
   // native CRUS_DECO_OFFLOAD lanes count (Java gates the call, native arms
   // the pool).
   static final int DECO_OFFLOAD;
   static {
      int v = 0;
      try {
         String s = System.getenv("CRUS_DECO_OFFLOAD");
         if (s != null) {
            v = Integer.parseInt(s.trim());
         }
      } catch (Throwable t) {
         v = 0;
      }
      DECO_OFFLOAD = Math.max(0, Math.min(4, v));
   }

   // cont-213: work-conserving FIFO deco queue (CRUS_DECO_Q=1; 0 = today's
   // direct populate path verbatim). populate no longer runs its chunk's deco
   // inline: it enqueues a WHOLE-CHUNK job (the full runChunk body — plan,
   // structures, batches, apply) and drains the queue work-conservingly: the
   // waiting populate worker POPS AND RUNS OTHER CHUNKS' jobs instead of
   // parking (today's decoAcquire hostage park). The ctx is acquired by the
   // EXECUTOR (decoAnyFree() probe gates the pop, so executors almost never
   // park on the pool), released in the executor's finally; the owner never
   // touches the ctx pool and waits on its job's done flag with 150us polls.
   //
   // Parity surface (deliberately narrow):
   //  - per-chunk batch->apply atomicity preserved 1:1 (the job = the same
   //    runChunk call on one thread with one ctx — the S1 ctx state machine
   //    never sees a different interleaving than today);
   //  - same threads, same pool: executors are moonrise worker threads (the
   //    threads populate already runs on), NOT new attached lanes — the
   //    cont-212 lane-pool REG/binding surface does not exist here;
   //  - cross-chunk run/apply order becomes FIFO (vs today's ctx-race free-
   //    for-all) — the cont-212 lane leg already proved the output is order-
   //    insensitive in practice (118/118 + decoab hash green under lane
   //    scheduling); the gates re-verify every leg.
   //  - no native changes: decoab/goldens run single-threaded native, the
   //    e2e region-diff/fill-hash verify the live pipeline.
   static final int DECO_Q;
   static {
      int v = 0;
      try {
         String s = System.getenv("CRUS_DECO_Q");
         if (s != null) {
            v = Integer.parseInt(s.trim());
         }
      } catch (Throwable t) {
         v = 0;
      }
      DECO_Q = Math.max(0, Math.min(1, v));
   }

   static final java.util.concurrent.ConcurrentLinkedQueue<DecoDriver.QJob> DECO_QUEUE = new java.util.concurrent.ConcurrentLinkedQueue<>();
   static volatile boolean Q_BROKEN = false;

   // One queued chunk deco. The reg/lim/cx/cz/cache snapshot mirrors exactly
   // what today's populate passes to runChunk; done is set by the executor's
   // finally (owner polls it).
   private static final class QJob {
      final DecoDriver driver;
      final WorldGenRegion reg;
      final LimitedRegion lim;
      final int cx;
      final int cz;
      final DecoDriver.CachedDeco cache;
      final java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean(false);

      QJob(DecoDriver var1, WorldGenRegion var2, LimitedRegion var3, int var4, int var5, DecoDriver.CachedDeco var6) {
         this.driver = var1;
         this.reg = var2;
         this.lim = var3;
         this.cx = var4;
         this.cz = var5;
         this.cache = var6;
      }
   }

   // Owner side: drain the FIFO until MY job is done. Work-conserving — poll
   // the queue first (steal = run another chunk's whole deco), park 150us
   // only when there is nothing runnable (queue empty OR no free ctx). The
   // park is a plain timed park: the thread leaves the ctx pool alone (no
   // decoAcquire hostage) and stays resumable by moonrise scheduling.
   private void drainUntilDone(DecoDriver.QJob var1) {
      long var2 = 0L;

      while (!var1.done.get()) {
         if (DECO_QUEUE.isEmpty() || !CrusstyChunkGenerator.decoAnyFree()) {
            long var4 = System.nanoTime();
            java.util.concurrent.locks.LockSupport.parkNanos(150000L);
            var2 += System.nanoTime() - var4;
            continue;
         }

         DecoDriver.QJob var6 = (DecoDriver.QJob)DECO_QUEUE.poll();
         if (var6 == null) {
            continue;
         }

         this.executeJob(var6);
      }

      DecoStats.Q_WAIT_NS.addAndGet(var2);
   }

   // Executor side: acquire a ctx (blocking decoAcquire, same wait class as
   // today), run the EXISTING runChunk body verbatim on this thread, release,
   // mark done. The REG ThreadLocal is bound/unbound around the run exactly
   // like populate does for the direct path.
   private void executeJob(DecoDriver.QJob var1) {
      long var2 = DecoStats.Q_EXEC_N.incrementAndGet();
      if ((var2 & 255L) == 0L) {
         LOG.info("[deco-q] exec=" + var2 + " q=" + DECO_QUEUE.size() + " waitMs=" + DecoStats.Q_WAIT_NS.get() / 1000000L);
      }

      ReentrantLock[] var4 = new ReentrantLock[1];
      long var5 = System.nanoTime();
      long var7 = CrusstyChunkGenerator.decoAcquire(var4);
      DecoStats.ACQ_TOTAL.addAndGet(System.nanoTime() - var5);
      DecoStats.ACQ_CALLS.incrementAndGet();
      if (var7 == 0L) {
         var1.done.set(true);
      } else {
         try {
            var1.driver.REG.set(var1.reg);
            long var9 = System.nanoTime();
            var1.driver.runChunk(var7, var1.cx, var1.cz, var1.lim, var1.cache);
            DecoStats.recordChunk(System.nanoTime() - var9);
            if (var1.cache != null) {
               DECO_CACHE.put(chunkKey(var1.cx, var1.cz), var1.cache);
            }
         } catch (Throwable var11) {
            LOG.warning("deco[q]: chunk " + var1.cx + "," + var1.cz + " failed: " + var11);
         } finally {
            var1.driver.REG.remove();
            CrusstyChunkGenerator.decoRelease(var4);
            var1.done.set(true);
         }
      }
   }

   // cont-207 BDIAG: honest per-thread CPU clock (ThreadMXBean — the sandbox
   // fakes native CLOCK_THREAD_CPUTIME_ID, ThreadMXBean is verified honest).
   private static final class BatchCpuClock {
      private volatile ThreadMXBean bean;

      ThreadMXBean getBean() {
         ThreadMXBean b = this.bean;
         if (b == null) {
            b = ManagementFactory.getThreadMXBean();
            if (b.isThreadCpuTimeSupported()) {
               b.setThreadCpuTimeEnabled(true);
            }
            this.bean = b;
         }

         return b;
      }
   }

   private static final BatchCpuClock BATCH_CPU = new BatchCpuClock();

   private DecoDriver(World var1) {
      this.world = var1;
   }

   public static void setup(World var0, String[] var1, String[][] var2, Map<String, Set<String>> var3, Set<String> var4, Object var5) {
      STATES = var1;
      BlockState[] var6 = new BlockState[var1.length];

      for (int var7 = 0; var7 < var1.length; var7++) {
         var6[var7] = state(var1[var7]);
      }

      STATE_FAST = var6;
      PLAN = var2;
      BIOME_FEATURES = var3;
      POSSIBLE_BIOMES = var4;
      NMS_GEN = var5 instanceof ChunkGenerator var8 ? var8 : null;
      var0.getPopulators().add(new DecoDriver(var0));
      ACTIVE = true;
   }

   public static boolean active() {
      return ACTIVE;
   }

   public static synchronized void setupOreTables(World var0, String[] var1) {
      STATES = var1;
      BlockState[] var2 = new BlockState[var1.length];

      for (int var3 = 0; var3 < var1.length; var3++) {
         var2[var3] = state(var1[var3]);
      }

      STATE_FAST = var2;
      ORE_BRIDGE = new DecoDriver(var0);
   }

   static String stateAt(int var0) {
      String[] var1 = STATES;
      return var1 != null && var0 >= 0 && var0 < var1.length ? var1[var0] : "idx" + var0;
   }

   static DecoDriver oreBridge() {
      return ORE_BRIDGE;
   }

   void hookRegion(WorldGenRegion var1) {
      if (var1 == null) {
         this.REG.remove();
      } else {
         this.REG.set(var1);
      }
   }

   private static int skipRing() {
      try {
         return Integer.parseInt(Objects.requireNonNullElse(System.getenv("CRUS_DECO_SKIP_RING"), "2").trim());
      } catch (Throwable var1) {
         return 2;
      }
   }

   private static boolean decoSkippable(int var0, int var1) {
      if (SKIP_RING <= 0) {
         return false;
      } else {
         // cont-235 phase 2: pre-arm skip-rect pin (kill-switch CRUS_POP_RECTPIN=0).
         // Before the crusgenstats window arm the stats rect is null and every
         // populate call ran unskipped — the CI=1 staging pyramid drain pulled
         // margin chunks through the deco step pre-arm and their features
         // cascaded into the rect-edge verdicts (cont-234 parity break). The
         // staged rect (CoverStage, armed at cruscover dispatch) restores the
         // canon skip semantics for the whole pre-arm span; in-window the
         // stats rect shadows this fallback. Default ON: canon legs carry no
         // pre-arm deco populates (popdiag pre=0), so the pin is a no-op for
         // the canon protocol and only fences the staging lane.
         if (RECTPIN && GenStats.windowRect() == null) {
            int[] var7 = CoverStage.stagedRect();
            if (var7 != null) {
               return skipRingDecision(var7, var0, var1);
            }
            return false;
         }
         int[] var2 = GenStats.windowRect();
         if (var2 == null) {
            return false;
         } else {
            return skipRingDecision(var2, var0, var1);
         }
      }
   }

   private static boolean skipRingDecision(int[] var2, int var0, int var1) {
      int var3 = var0 < var2[0] ? var2[0] - var0 : Math.max(0, var0 - (var2[0] + var2[2]));
      int var4 = var1 < var2[1] ? var2[1] - var1 : Math.max(0, var1 - (var2[1] + var2[2]));
      return Math.max(var3, var4) >= SKIP_RING;
   }

   public void populate(WorldInfo var1, Random var2, int var3, int var4, LimitedRegion var5) {
      if (ACTIVE && STATES != null && PLAN != null) {
         // cont-235 phase 1 diag: arm-state x skip-decision attribution for
         // every populate call (CRUS_POP_DIAG=1 legs only). The cont-234 CI=1
         // break (skip 60->0, rect-border diffs) is hypothesized to come from
         // pre-arm populate calls running the margin deco unskipped.
         if (DecoStats.POP_DIAG) {
            boolean armedNow = GenStats.windowRect() != null;
            boolean skipNow = decoSkippable(var3, var4);
            if (armedNow) {
               DecoStats.POP_POSTARM_N.incrementAndGet();
            } else {
               DecoStats.POP_PREARM_N.incrementAndGet();
            }
            if (skipNow) {
               if (armedNow) {
                  DecoStats.POP_SKIP_POSTARM_N.incrementAndGet();
               } else {
                  DecoStats.POP_SKIP_PREARM_N.incrementAndGet();
               }
            }
            DecoStats.diagLine("pop " + var3 + " " + var4 + " armed=" + armedNow + " skip=" + skipNow);
         }
         if (decoSkippable(var3, var4)) {
            DecoStats.SKIP_COUNT.incrementAndGet();
         } else {
            WorldGenRegion var6;
            try {
               var6 = (WorldGenRegion)((CraftLimitedRegion)var5).getHandle();
            } catch (Throwable var28) {
               ACTIVE = false;
               LOG.warning("deco: region unwrap failed, native deco disabled: " + var28);
               return;
            }

            if (CACHE_MODE == 2) {
               DecoDriver.CachedDeco var7 = DECO_CACHE.get(chunkKey(var3, var4));
               if (var7 != null) {
                  this.REG.set(var6);

                  try {
                     long var30 = System.nanoTime();
                     this.replayDeco(var7, var3, var4);
                     DecoStats.recordChunk(System.nanoTime() - var30);
                     DecoStats.REPLAY_COUNT.incrementAndGet();
                  } catch (Throwable var24) {
                     LOG.warning("deco: replay chunk " + var3 + "," + var4 + " failed: " + var24);
                  } finally {
                     this.REG.remove();
                  }

                  return;
               }

               DecoStats.REPLAY_MISS.incrementAndGet();
            }

            this.REG.set(var6);

            if (DECO_Q > 0 && !Q_BROKEN) {
               // cont-213: FIFO queue lane — enqueue the whole-chunk job and
               // drain work-conservingly (steal other chunks' jobs while
               // waiting). The ctx is owned by the EXECUTOR (acquired and
               // released inside executeJob), so the owner never parks on
               // the pool. Any failure here disables the lane for the
               // session (Q_BROKEN) — subsequent chunks take the direct
               // path below; this chunk's job either ran or the failure is
               // logged.
               try {
                  DecoDriver.QJob varQ = new DecoDriver.QJob(this, var6, var5, var3, var4, CACHE_MODE == 1 ? new DecoDriver.CachedDeco() : null);
                  DECO_QUEUE.add(varQ);
                  this.drainUntilDone(varQ);
               } catch (Throwable varQF) {
                  Q_BROKEN = true;
                  LOG.warning("deco[q]: queue lane failed once, disabled for session: " + varQF);
               } finally {
                  this.REG.remove();
               }

               return;
            }

            ReentrantLock[] var29 = new ReentrantLock[1];
            // cont-175: ctx-pool wait timer (outside recordChunk — the run
            // walls never saw this; the wave-vs-calls-sum arithmetic needs it)
            long varACQ0 = System.nanoTime();
            long var8 = CrusstyChunkGenerator.decoAcquire(var29);
            DecoStats.ACQ_TOTAL.addAndGet(System.nanoTime() - varACQ0);
            DecoStats.ACQ_CALLS.incrementAndGet();
            if (var8 != 0L) {
               try {
                  long var10 = System.nanoTime();
                  DecoDriver.CachedDeco var12 = CACHE_MODE == 1 ? new DecoDriver.CachedDeco() : null;
                  this.runChunk(var8, var3, var4, var5, var12);
                  DecoStats.recordChunk(System.nanoTime() - var10);
                  if (var12 != null) {
                     DECO_CACHE.put(chunkKey(var3, var4), var12);
                  }
               } catch (Throwable var26) {
                  LOG.warning("deco: chunk " + var3 + "," + var4 + " failed: " + var26);
               } finally {
                  CrusstyChunkGenerator.decoRelease(var29);
                  this.REG.remove();
               }
            }
         }
      }
   }

   private void replayDeco(DecoDriver.CachedDeco var1, int var2, int var3) {
      int var4 = var2 << 4;
      int var5 = var3 << 4;
      int var6 = this.reg().getMinY();
      long var7 = ChunkGenNative.decoDecoSeed(this.world.getSeed(), var4, var5);
      long var9 = System.nanoTime();
      int var11 = 0;
      ArrayList var12 = var1.timeline;
      int var13 = 0;

      for (int var14 = var12.size(); var13 < var14; var13++) {
         Object var15 = var12.get(var13);
         if (!(var15 instanceof int[] var16)) {
            if (var15 instanceof DecoDriver.DelegRec var17) {
               this.delegateVanilla(var17.name, var17.step, var17.gid, var7, var4, var6, var5);
            }
         } else {
            int var18 = var16.length / 6;

            for (int var19 = 0; var19 < var18; var19++) {
               applyOpStatic(this.reg(), var4, var5, var16, var19 * 6);
            }

            var11 += var18;
         }
      }

      DecoStats.REPLAY_APPLY.addAndGet(System.nanoTime() - var9);
      DecoStats.REPLAY_OPS.addAndGet(var11);
   }

   private static void recordSeg(DecoDriver.CachedDeco var0, int[] var1, int var2, int var3) {
      if (var0 != null && var3 > 0) {
         int[] var4 = Arrays.copyOfRange(var1, var2, var2 + var3 * 6);
         var0.timeline.add(var4);
         var0.opsTotal += var3;
      }
   }

   private static void recordDeleg(DecoDriver.CachedDeco var0, String var1, int var2, int var3) {
      if (var0 != null) {
         var0.timeline.add(new DecoDriver.DelegRec(var1, var2, var3));
      }
   }

   private static void sendStateFlags(long var0) {
      try {
         byte[] var2 = new byte[STATES.length];

         for (int var3 = 0; var3 < STATES.length; var3++) {
            BlockState var4 = state(STATES[var3]);
            if (var4 != null) {
               var2[var3] = (byte)((var4.isAir() ? 1 : 0) | (var4.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) ? 2 : 0) | (var4.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) ? 4 : 0));
            }
         }

         ChunkGenNative.decoSetFlags(var0, var2);
      } catch (Throwable var5) {
         LOG.warning("deco: state-flags handshake failed (WG hm update-on-write off): " + var5);
      }
   }

   private void runChunk(long var1, int var3, int var4, LimitedRegion var5, DecoDriver.CachedDeco var6) {
      if (!FLAGS_SENT) {
         FLAGS_SENT = true;
         sendStateFlags(var1);
      }

      boolean var7 = !FIRST_LOGGED;
      FIRST_LOGGED = true;
      int var8 = var3 << 4;
      int var9 = var4 << 4;
      int var10 = this.reg().getMinY();
      int var11 = this.reg().getMaxY();
      long var12 = this.world.getSeed();
      long var14 = ChunkGenNative.decoDecoSeed(var12, var8, var9);

      long var16;
      try {
         var16 = BiomeManager.obfuscateSeed(var12);
      } catch (Throwable var31) {
         var16 = 0L;
      }

      ChunkGenNative.decoChunkBegin(var1, var3, var4, this.reg().getMinSectionY(), var16);
      DecoStats.diagLine("run " + var3 + " " + var4);
      // cont-199 STRUCT POOL: submit BEFORE the plan phase (biome reads only,
      // no block writes) so the ~4.5ms of vanilla structure placement runs on
      // the pool while the lane plans. The lane joins right before its first
      // feature batch.
      java.util.concurrent.Future<Object> structFut = null;
      if (STRUCT_POOL_N > 0) {
         final WorldGenRegion sreg = this.reg();
         final long sseed = var14;
         final int scx = var3;
         final int scz = var4;
         structFut = STRUCT_POOL.submit(() -> {
            runStructuresIn(sreg, sseed, scx, scz);
            return null;
         });
      }
      long var18 = System.nanoTime();
      long var20 = System.nanoTime();
      String[] var22 = this.regionBiomes(var3, var4);
      DecoStats.PLAN_BIOMES.addAndGet(System.nanoTime() - var20);
      int var23 = this.PLAN_TOTAL() * 2 + 16;
      int[] var24 = RUNS_BUF.get();
      if (var24 == null || var24.length < var23) {
         var24 = new int[Math.max(var23, var24 == null ? 0 : var24.length * 2)];
         RUNS_BUF.set(var24);
      }

      int var25 = ChunkGenNative.decoChunkPlan(var1, var22, var24);
      // cont-197: compact out the perma-missing delegate names BEFORE any
      // batch crossing — the pack features absent from the SERVER registry
      // (.dpz invisible to Paper) delegate into "placed feature missing in
      // registry" -> DELEGATE_MISSING -> a silent no-op, but every such run
      // still costs a DELEG batch boundary + the Java delegate hop (~2ms
      // wall each, 206 runs/window). After the first chunk learns the
      // missing set, the entries are dropped from the runs array: the output
      // is bit-identical (the delegate never placed anything) and each
      // feature run re-seeds independently (setFeatureSeed(deco, gid, step)),
      // so removing dead runs does not touch the surviving runs' streams.
      var25 = compactMissingRuns(var24, var25);
      DecoStats.PLAN_TOTAL.addAndGet(System.nanoTime() - var18);
      if (var7) {
         StringBuilder var26 = new StringBuilder();

         for (String var30 : var22) {
            var26.append(var30).append(' ');
         }

         LOG.info("[deco-dbg] biomes(" + var22.length + ")=" + var26 + " runs=" + var25);
      }

      int[] var32 = OPS_BUF.get();
      if (var32 == null) {
         var32 = new int[393216];
         OPS_BUF.set(var32);
      }

      int[] var33 = DROP_BUF.get();
      if (var33 == null) {
         var33 = new int[3072];
         DROP_BUF.set(var33);
      }

      int var34 = 0;
      long var36 = System.nanoTime();
      if (structFut != null) {
         try {
            structFut.get();
         } catch (java.util.concurrent.ExecutionException ee) {
            Throwable c = ee.getCause();
            if (c instanceof RuntimeException re) throw re;
            if (c instanceof Error er) throw er;
            throw new RuntimeException(c);
         } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ie);
         }
      } else {
         this.runStructures(var14, var3, var4);
      }
      DecoStats.STRUCT_TOTAL.addAndGet(System.nanoTime() - var36);
      if (S1_SUBBATCH && !S1_BATCH_BROKEN) {
         var34 = this.runChunkBatched(var1, var14, var8, var10, var9, var11, var24, var25, var32, var33, var7, var6);
      } else {
         var34 = this.runPerFeature(var1, var14, var8, var10, var9, var11, var24, var25, 0, var32, var33, var7, var6);
      }

      DecoStats.OPS_TOTAL.addAndGet(var34);
      if (var7) {
         LOG.info("[deco-dbg] totalOps=" + var34);
      }
   }

   private int runPerFeature(
      long var1,
      long var3,
      int var5,
      int var6,
      int var7,
      int var8,
      int[] var9,
      int var10,
      int var11,
      int[] var12,
      int[] var13,
      boolean var14,
      DecoDriver.CachedDeco var15
   ) {
      int var16 = 0;
      long var17 = 0L;
      long var19 = 0L;

      for (int var21 = var11; var21 < var10; var21++) {
         int var22 = var9[var21 * 2];
         int var23 = var9[var21 * 2 + 1];
         if (var22 < 0) {
            break;
         }

         DecoStats.FEATURES_TOTAL.incrementAndGet();
         long var24 = System.nanoTime();
         int var26 = ChunkGenNative.decoRunFeature(var1, var3, -1L, var5, var6, var7, var8, var22, var23, this, var12);
         long var27 = System.nanoTime() - var24;
         var17 += var27;
         DecoStats.RUN_BY_NAME.merge(PLAN[var22][var23], new long[]{var27, 1L}, (var0, var1x) -> {
            var0[0] += var1x[0];
            var0[1] += var1x[1];
            return (long[])var0;
         });
         if (var26 == -2) {
            long var29 = System.nanoTime();
            recordDeleg(var15, PLAN[var22][var23], var22, var23);
            this.delegateVanilla(PLAN[var22][var23], var22, var23, var3, var5, var6, var7);
            ChunkGenNative.decoDelegateMark(var1);
            DecoStats.DELEGATE_TOTAL.addAndGet(System.nanoTime() - var29);
            DecoStats.DELEGATE_COUNT.incrementAndGet();
            DecoStats.DELEGATE_NAMES.merge(PLAN[var22][var23], 1L, Long::sum);
         } else {
            if (var14 && (var26 < 0 || var21 == 0)) {
               LOG.info("[deco-dbg] run k=" + var21 + " step=" + var22 + " gid=" + var23 + " -> n=" + var26);
            }

            if (var26 > 0) {
               var16 += var26;
               recordSeg(var15, var12, 0, var26);
            }

            long var33 = System.nanoTime();
            int var31 = 0;

            for (int var32 = 0; var32 < var26; var32++) {
               if (!applyOpStatic(this.reg(), var5, var7, var12, var32 * 6)) {
                  if (var31 * 3 + 2 >= var13.length) {
                     var13 = Arrays.copyOf(var13, var13.length * 2);
                  }

                  var13[var31 * 3] = var12[var32 * 6];
                  var13[var31 * 3 + 1] = var12[var32 * 6 + 1];
                  var13[var31 * 3 + 2] = var12[var32 * 6 + 2];
                  var31++;
               }
            }

            if (var31 > 0) {
               ChunkGenNative.decoOpsDropped(var1, var13, var31);
            }

            var19 += System.nanoTime() - var33;
         }
      }

      DecoStats.RUN_TOTAL.addAndGet(var17);
      DecoStats.APPLY_TOTAL.addAndGet(var19);
      return var16;
   }

   /**
    * cont-197: drop the runs whose placed feature is a known silent no-op
    * delegate (DELEGATE_MISSING = the pack names the server registry does
    * not have; .dpz packs are invisible to Paper's vanilla registry, only
    * the native loader reads them). In-place compaction of the (step, gid)
    * pair array; returns the new run count. The plan order of the surviving
    * runs is preserved 1:1.
    */
   private static int compactMissingRuns(int[] var0, int var1) {
      Set<String> var2 = DELEGATE_MISSING;
      if (var2.isEmpty() || var1 <= 0) {
         return var1;
      }
      String[][] var3 = PLAN;
      if (var3 == null) {
         return var1;
      }
      int var4 = 0;
      for (int var5 = 0; var5 < var1; var5++) {
         int var6 = var0[var5 * 2];
         int var7 = var0[var5 * 2 + 1];
         String var8 = var6 >= 0 && var6 < var3.length
            && var7 >= 0 && var7 < var3[var6].length ? var3[var6][var7] : null;
         if (var8 == null || !var2.contains(var8)) {
            if (var4 != var5) {
               var0[var4 * 2] = var6;
               var0[var4 * 2 + 1] = var7;
            }
            var4++;
         }
      }
      return var4;
   }

   private int runChunkBatched(
      long var1, long var3, int var5, int var6, int var7, int var8, int[] var9, int var10, int[] var11, int[] var12, boolean var13, DecoDriver.CachedDeco var14
   ) {
      int var15 = 0;
      long var16 = 0L;
      long var18 = 0L;
      int[] var20 = PER_RUN_BUF.get();
      // cont-200 per-run attribution: 2 slots per run (op-count, native dt_us)
      if (var20 == null || var20.length < var10 * 2) {
         var20 = new int[Math.max(var10 * 2, 128)];
         PER_RUN_BUF.set(var20);
      }

      int[] var21 = META_BUF.get();
      if (var21 == null) {
         var21 = new int[3];
         META_BUF.set(var21);
      }

      int var22 = 0;

      while (var22 < var10) {
         long var23 = System.nanoTime();
         long var23cpu = BATCH_CPU.getBean().getThreadCpuTime(Thread.currentThread().getId());

         int var25;
         try {
            if (DECO_OFFLOAD > 0) {
               // cont-212: the batch runs on a native deco lane (submit+wait
               // fused in one JNI crossing — this thread parks on the pool
               // condvar); the region rides along for the lane's REG binding.
               var25 = ChunkGenNative.decoRunBatchOffload(var1, var3, -1L, var5, var6, var7, var8, var9, var10, var22, this, var11, var20, var21, this.reg());
            } else {
               var25 = ChunkGenNative.decoRunBatch(var1, var3, -1L, var5, var6, var7, var8, var9, var10, var22, this, var11, var20, var21);
            }
         } catch (Throwable var43) {
            S1_BATCH_BROKEN = true;
            LOG.warning("deco: decoRunBatch unavailable, S1 lane off for this session: " + var43);
            break;
         }

         long var26 = System.nanoTime() - var23;
         long var26cpu = BATCH_CPU.getBean().getThreadCpuTime(Thread.currentThread().getId()) - var23cpu;
         int var28 = var21[0];
         int var29 = var21[1];
         int var30 = var21[2];
         if (var25 != -1 && var28 >= 0 && var28 <= var10 - var22 && var30 >= 0) {
            // cont-214c: drop the batch's written sections from the native
            // SNAP_POOL BEFORE the ops apply (the pool entry for a section
            // must never outlive the Java state it mirrors). No-op unless
            // CRUS_SNAP_POOL=1 (the native side double-checks the gate).
            if (SNAP_POOL_ON) {
               ChunkGenNative.decoSnapTakeTouched(var1);
            }
            var16 += var26;
            DecoStats.S1_BATCHES.incrementAndGet();
            DecoStats.S1_BATCH_RUNS.addAndGet(var28);
            // cont-175: per-kind batch wall (the honest per-call economics —
            // batchWall/n dilution in RUN_BY_NAME hides boundary-led calls)
            long[] var45k = DecoStats.BATCH_BY_KIND.computeIfAbsent(var29, k0 -> new long[4]);
            var45k[0] += var26;
            var45k[1] += 1;
            var45k[2] += var28;
            // cont-207 BDIAG: slot 3 = the honest thread-CPU of the batch call.
            // The sandbox fakes CLOCK_THREAD_CPUTIME_ID for native clock_gettime
            // (sleep 100ms reports 101ms CPU) but ThreadMXBean's per-thread CPU
            // is honest (sleep→~0, spin→wall). cpu ≪ wall ⇒ the JNI call
            // blocks; cpu ≈ wall ⇒ the runs genuinely compute.
            var45k[3] += var26cpu;
            long var31 = System.nanoTime();
            int var33 = 0;
            boolean var34 = var28 == 0 && var30 > 0;
            int var35 = var34 ? 1 : var28;
            // cont-233 phase 1: batch-scope apply-class accounting (plain
            // locals, batch-end adds — see DecoStats.AP_* notes). fast = RAW
            // op applied via the cached section setBlockState; fastOut = RAW
            // out-of-section (recorded); slow = full-chain applyOpStatic;
            // mark = FLAG_POSTPROC markPosForPostProcessing; rec = ops pushed
            // into the decoOpsDropped buffer (false returns incl. marks).
            int apFast = 0, apFastOut = 0, apSlow = 0, apMark = 0, apRec = 0;
            long apFastNs = 0, apSlowNs = 0, apMarkNs = 0;
            // cont-217: hoist reg() out of the per-op loop — this.reg() was a
            // ThreadLocal.get PER OP (1.49M/window); after GC the map probe
            // misses (getEntryAfterMiss) and expunges stale entries with
            // Reference.refersTo per slot (~5-6% of P1 worker wall in the AP
            // profile). One get per batch; the region is immutable per batch.
            final WorldGenRegion varRegBatch = this.reg();

            for (int var36 = 0; var36 < var35; var36++) {
               int var37 = var22 + var36;
               int var38 = var9[var37 * 2];
               int var39 = var9[var37 * 2 + 1];
               int var40 = var34 ? var30 : var20[var36 * 2];
               // cont-200 per-run attribution: the NATIVE per-run wall
               // (dt_us x 1000 = ns) instead of the batch-wall even split —
               // the even split averaged identical totals over same-pattern
               // features (run-top quantization artifact).
               long varDT = var34 ? var26 / Math.max(var35, 1) : (long)var20[var36 * 2 + 1] * 1000L;
               DecoStats.FEATURES_TOTAL.incrementAndGet();
               DecoStats.RUN_BY_NAME.merge(PLAN[var38][var39], new long[]{varDT, 1L}, (var0, var1x) -> {
                  var0[0] += var1x[0];
                  var0[1] += var1x[1];
                  return (long[])var0;
               });
               if (var13 && var37 == 0) {
                  LOG.info("[deco-dbg] batch run 0 step=" + var38 + " gid=" + var39 + " -> n=" + var40 + " (S1 lane)");
               }

               int var41 = 0;
               // cont-217 bulk fast-path apply with a section RUN-CACHE.
               // The per-op applyOpStatic resolved WorldGenRegion.getChunk +
               // getSectionIndex + getSection for EVERY op (~1.49M/window);
               // ops arrive in feature order — consecutive ops almost always
               // land in the same section (ore veins, leaf runs). This loop
               // replicates the flag&16 section fast path EXACTLY (same
               // state mutations, same setBlockState(pos..., false)) with
               // the last (chunk, section) pair cached, and routes every
               // other op through applyOpStatic unchanged (identical
               // return/dropped-op semantics).
               int var41rCx = Integer.MIN_VALUE;
               int var41rCz = Integer.MIN_VALUE;
               ChunkAccess var41rChunk = null;
               int var41rSecIdx = Integer.MIN_VALUE;
               LevelChunkSection var41rSec = null;
               // exact-tuple state cache (16 direct slots, full compare — no
               // bit-packing, so no key-collision risk): (stateId, flag, prop)
               final int[] var41cS = new int[16];
               final int[] var41cF = new int[16];
               final int[] var41cP = new int[16];
               final BlockState[] var41cV = new BlockState[16];

               for (int var42 = 0; var42 < var40; var42++) {
                  int var42o = (var33 + var42) * 6;
                  int var42f = var11[var42o + 4];
                  if ((var42f & 32) == 0 && (var42f & 16) != 0) {
                     int var42st = var11[var42o + 3];
                     BlockState var42base = null;
                     if (var42st >= 0 && var42st < STATES.length) {
                        BlockState[] var42sf = STATE_FAST;
                        var42base = var42sf != null && var42st < var42sf.length
                           ? var42sf[var42st]
                           : state(STATES[var42st]);
                        if (var42base == null) {
                           long apT0 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                           boolean apOk = applyOpStatic(varRegBatch, var5, var7, var11, var42o);
                           if (DecoStats.APPLY_PROF) {
                              apSlowNs += System.nanoTime() - apT0;
                           }
                           apSlow++;
                           if (!apOk) {
                              if (var41 * 3 + 2 >= var12.length) {
                                 var12 = Arrays.copyOf(var12, var12.length * 2);
                              }
                              var12[var41 * 3] = var11[var42o];
                              var12[var41 * 3 + 1] = var11[var42o + 1];
                              var12[var41 * 3 + 2] = var11[var42o + 2];
                              var41++;
                              apRec++;
                           }
                           continue;
                        }
                     } else {
                        long apT0 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                        boolean apOk = applyOpStatic(varRegBatch, var5, var7, var11, var42o);
                        if (DecoStats.APPLY_PROF) {
                           apSlowNs += System.nanoTime() - apT0;
                        }
                        apSlow++;
                        if (!apOk) {
                           if (var41 * 3 + 2 >= var12.length) {
                              var12 = Arrays.copyOf(var12, var12.length * 2);
                           }
                           var12[var41 * 3] = var11[var42o];
                           var12[var41 * 3 + 1] = var11[var42o + 1];
                           var12[var41 * 3 + 2] = var11[var42o + 2];
                           var41++;
                           apRec++;
                        }
                        continue;
                     }

                     int var42pr = var11[var42o + 5];
                     int var42slot = (var42st * 31 + var42f * 7 + var42pr) & 15;
                     BlockState var42s = var41cV[var42slot];
                     if (var42s == null || var41cS[var42slot] != var42st + 1
                        || var41cF[var42slot] != var42f || var41cP[var42slot] != var42pr) {
                        var42s = var42base;
                        if ((var42f & 2) != 0) {
                           try {
                              int var42ax = var42f >> 2 & 3;
                              var42s = (BlockState)var42s.trySetValue(RotatedPillarBlock.AXIS, AXES[var42ax]);
                           } catch (Throwable var42t) {
                           }
                        }
                        if ((var42f & 2) == 0 && (var42f & 192) == 0 && var42pr != 0) {
                           try {
                              int var42d = var42pr & 15;
                              if (var42d >= 1 && var42d <= 7) {
                                 var42s = (BlockState)var42s.trySetValue(BlockStateProperties.DISTANCE, var42d);
                              }
                              if ((var42pr & 16) != 0) {
                                 var42s = (BlockState)var42s.trySetValue(BlockStateProperties.WATERLOGGED, Boolean.TRUE);
                              }
                           } catch (Throwable var42t) {
                           }
                        }
                        var41cS[var42slot] = var42st + 1;
                        var41cF[var42slot] = var42f;
                        var41cP[var42slot] = var42pr;
                        var41cV[var42slot] = var42s;
                     }

                     int var42wx = var5 + var11[var42o];
                     int var42wy = var11[var42o + 1];
                     int var42wz = var7 + var11[var42o + 2];
                     int var42cx = var42wx >> 4;
                     int var42cz = var42wz >> 4;
                     if (var42cx != var41rCx || var42cz != var41rCz) {
                        var41rChunk = varRegBatch.getChunk(var42cx, var42cz);
                        var41rCx = var42cx;
                        var41rCz = var42cz;
                        var41rSecIdx = Integer.MIN_VALUE;
                     }
                     int var42si = varRegBatch.getSectionIndex(var42wy);
                     if (var42si < 0 || var42si >= var41rChunk.getSectionsCount()) {
                        // mirror applyOpStatic's out-of-section answer: false
                        // (the op is recorded dropped, same as before)
                        apFastOut++;
                        apRec++;
                        if (var41 * 3 + 2 >= var12.length) {
                           var12 = Arrays.copyOf(var12, var12.length * 2);
                        }
                        var12[var41 * 3] = var11[var42o];
                        var12[var41 * 3 + 1] = var11[var42o + 1];
                        var12[var41 * 3 + 2] = var11[var42o + 2];
                        var41++;
                        continue;
                     }
                     if (var42si != var41rSecIdx) {
                        var41rSec = var41rChunk.getSection(var42si);
                        var41rSecIdx = var42si;
                     }
                     long apT0 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                     if (!DecoStats.APPLY_SKIP) {
                        var41rSec.setBlockState(var42wx & 15, var42wy & 15, var42wz & 15, var42s, false);
                     }
                     if (DecoStats.APPLY_PROF) {
                        apFastNs += System.nanoTime() - apT0;
                     }
                     apFast++;
                  } else {
                     long apT0 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                     boolean apOk = applyOpStatic(varRegBatch, var5, var7, var11, var42o);
                     if (DecoStats.APPLY_PROF) {
                        long apD = System.nanoTime() - apT0;
                        if ((var42f & 32) != 0) {
                           apMarkNs += apD;
                        } else {
                           apSlowNs += apD;
                        }
                     }
                     if ((var42f & 32) != 0) {
                        apMark++;
                     } else {
                        apSlow++;
                     }
                     if (!apOk) {
                        if (var41 * 3 + 2 >= var12.length) {
                           var12 = Arrays.copyOf(var12, var12.length * 2);
                        }
                        var12[var41 * 3] = var11[var42o];
                        var12[var41 * 3 + 1] = var11[var42o + 1];
                        var12[var41 * 3 + 2] = var11[var42o + 2];
                        var41++;
                        apRec++;
                     }
                  }
               }

               if (var41 > 0) {
                  ChunkGenNative.decoOpsDropped(var1, var12, var41);
               }

               var33 += var40;
            }

            // cont-233 phase 1: BATCH-end accounting adds (after the per-run
            // loop — 8 RMW per batch call, sub-noise; see DecoStats.AP_* notes.
            // First instrument build placed these per-RUN: apFast accumulated
            // across runs inside the loop → quadratic over-count, counts and
            // spans both ~40x — caught on the first APPLY leg, fixed verbatim.)
            if (apFast != 0) DecoStats.AP_FAST_N.addAndGet(apFast);
            if (apFastOut != 0) DecoStats.AP_FAST_OUT_N.addAndGet(apFastOut);
            if (apSlow != 0) DecoStats.AP_SLOW_N.addAndGet(apSlow);
            if (apMark != 0) DecoStats.AP_MARK_N.addAndGet(apMark);
            if (apRec != 0) DecoStats.AP_REC_N.addAndGet(apRec);
            if (apFastNs != 0) DecoStats.AP_FAST_NS.addAndGet(apFastNs);
            if (apSlowNs != 0) DecoStats.AP_SLOW_NS.addAndGet(apSlowNs);
            if (apMarkNs != 0) DecoStats.AP_MARK_NS.addAndGet(apMarkNs);

            var18 += System.nanoTime() - var31;
            var15 += var30;
            recordSeg(var14, var11, 0, var30);
            var22 += var28;
            if (var29 == 1) {
               long var44 = System.nanoTime();
               if (SNAP_POOL_ON) {
                  // cont-214c: the delegate writes sections through the region
                  // directly — flush the whole pool namespace.
                  ChunkGenNative.decoSnapPoolClear(var1);
               }
               int var45 = var9[var22 * 2];
               int var46 = var9[var22 * 2 + 1];
               recordDeleg(var14, PLAN[var45][var46], var45, var46);
               this.delegateVanilla(PLAN[var45][var46], var45, var46, var3, var5, var6, var7);
               ChunkGenNative.decoDelegateMark(var1);
               DecoStats.DELEGATE_TOTAL.addAndGet(System.nanoTime() - var44);
               DecoStats.DELEGATE_COUNT.incrementAndGet();
               DecoStats.DELEGATE_NAMES.merge(PLAN[var45][var46], 1L, Long::sum);
               var22++;
            } else if (var29 == 4) {
               LOG.warning("deco: batch panic at run " + var22 + " — skipped, batch continues");
               var22++;
            }

            if (var28 != 0 || var29 != 0 && (var29 != 3 || var30 != 0)) {
               continue;
            }

            if (SNAP_POOL_ON) {
               // cont-214c: the per-feature fallback re-runs fetches against
               // its own loader — drop the staged keys and flush the pool so
               // no batch-path entry can go stale under the fallback applies.
               ChunkGenNative.decoSnapTakeTouched(var1);
               ChunkGenNative.decoSnapPoolClear(var1);
            }
            LOG.warning("deco: S1 batch stall (done=" + var28 + " kind=" + var29 + ") — per-feature fallback at run " + var22);
            break;
         }

         LOG.warning("deco: decoRunBatch hard failure (n=" + var25 + " done=" + var28 + ") — per-feature fallback at run " + var22);
         break;
      }

      DecoStats.RUN_TOTAL.addAndGet(var16);
      DecoStats.APPLY_TOTAL.addAndGet(var18);
      if (var22 < var10) {
         var15 += this.runPerFeature(var1, var3, var5, var6, var7, var8, var9, var10, var22, var11, var12, var13, var14);
      }

      return var15;
   }

   private void delegateVanilla(String var1, int var2, int var3, long var4, int var6, int var7, int var8) {
      if (NMS_GEN != null && this.reg() != null) {
         try {
            Reference var9 = DELEGATE_HOLDER.get(var1);
            if (var9 == null) {
               if (DELEGATE_MISSING.contains(var1)) {
                  return;
               }

               Optional var10 = this.reg().registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).get(Identifier.parse(var1));
               if (var10.isEmpty()) {
                  LOG.warning("deco delegate: placed feature missing in registry: " + var1);
                  DELEGATE_MISSING.add(var1);
                  return;
               }

               var9 = (Reference)var10.get();
               DELEGATE_HOLDER.put(var1, var9);
            }

            WorldgenRandom var12 = new WorldgenRandom(new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
            var12.setFeatureSeed(var4, var3, var2);
            new FeaturePlacer(this.reg(), NMS_GEN).placeWithBiomeCheck((PlacedFeature)var9.value(), var12, new BlockPos(var6, var7, var8));
         } catch (Throwable var11) {
            LOG.warning("deco delegate failed for " + var1 + ": " + var11);
         }
      }
   }

   private void runStructures(long var1, int var3, int var4) {
      runStructuresIn(this.reg(), var1, var3, var4);
   }

   // cont-199 struct-pool: the body takes the region EXPLICITLY (the
   // pool thread has no REG ThreadLocal entry); all state it touches is
   // either task-local (WorldgenRandom, locals) or shared-read (static
   // maps, DecoStats atomics). Vanilla per-chunk order structures->
   // features is preserved by the lane waiting before its first batch.
   private void runStructuresIn(WorldGenRegion region, long var1, int var3, int var4) {
      if (NMS_GEN != null && region != null) {
         long var5 = System.nanoTime();
         boolean var7 = false;
         long var8 = System.nanoTime();

         for (int var10 = -1; var10 <= 1 && !var7; var10++) {
            for (int var11 = -1; var11 <= 1; var11++) {
               if (region.getChunk(var3 + var11, var4 + var10).getAllReferences().size() > 0) {
                  var7 = true;
                  break;
               }
            }
         }

         DecoStats.STRUCT_GATE_NS.addAndGet(System.nanoTime() - var8);
         if (var7) {
            long varPre0 = System.nanoTime();
            try {
               Map<Integer, List<Structure>> var33 = STRUCT_BY_STEP;
               if (var33 == null) {
                  Registry<Structure> var34 = (Registry<Structure>)region.registryAccess().lookupOrThrow(Registries.STRUCTURE);
                  var33 = var34.stream().collect(Collectors.groupingBy(var0 -> var0.step().ordinal()));
                  STRUCT_BY_STEP = var33;
                  HashMap<Structure, String> var12 = new HashMap<>();

                  for (ResourceKey<Structure> var14 : var34.registryKeySet()) {
                     var12.put((Structure)var34.getValue(var14), var14.toString());
                  }

                  STRUCT_NAMES = var12;
               }

               WorldgenRandom var35 = new WorldgenRandom(new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
               SectionPos var36 = SectionPos.of(new ChunkPos(var3, var4), region.getMinSectionY());
               DecoStats.STRUCT_PRE_NS.addAndGet(System.nanoTime() - varPre0);
               DecoStats.STRUCT_PRE_N.incrementAndGet();
               long var37 = System.nanoTime();
               StructureManager var15 = region.getLevel().structureManager().forWorldGenRegion(region);
               if (!var15.shouldGenerateStructures()) {
                  return;
               }

               BoundingBox var16 = writableAreaIn(region);
               int var17 = Math.max(Decoration.values().length, PLAN.length);
               DecoStats.STRUCT_SETUP_NS.addAndGet(System.nanoTime() - var37);
               long var18 = System.nanoTime();
               boolean ffAborted = false;
               FfCtx ffCtx = FF_MODE > 0 ? FfCtx.of(region) : null;

               outerStruct:
               for (int var20 = 0; var20 < var17; var20++) {
                  int var21 = 0;

                  for (Structure var23 : var33.getOrDefault(var20, List.of())) {
                     var35.setFeatureSeed(var1, var21, var20);

                     try {
                        region.setCurrentlyGenerating(() -> structName(var23));
                     } catch (Throwable var31) {
                     }

                     long var24 = System.nanoTime();
                     List<StructureStart> var26 = var15.startsForStructure(var3, var4, var23);
                     DecoStats.STRUCT_STARTS_NS.addAndGet(System.nanoTime() - var24);
                     DecoStats.STRUCT_START_CALLS.incrementAndGet();

                     for (StructureStart var28 : var26) {
                        long var29 = System.nanoTime();
                        // cont-181 abort probe: time the throwing placeInChunk
                        // separately, then rethrow — vanilla semantics unchanged
                        // (exception still breaks the whole structures loop).
                        // cont-181 fast-fail: when the piece loop's FIRST level
                        // access is the biome center query and that query's chunk
                        // is beyond the region's dependency ring (pure position
                        // arithmetic), vanilla throws BEFORE placing any block —
                        // the whole call is skippable with identical output.
                        if (FF_MODE > 0 && ffWouldThrowFirstQuery(var28, var16, var3, var4, ffCtx)) {
                           if (FF_MODE == 2) {
                              // VERIFY mode: run the real call anyway and check
                              // the skip decision against vanilla behavior.
                              int[] cc = ffClipCenter(var28, var16);
                              int dist = cc == null ? -1 : Math.max(Math.abs(cc[0] - var3), Math.abs(cc[1] - var4));
                              try {
                                 var28.placeInChunk(region, var15, NMS_GEN, var35, var16, new ChunkPos(var3, var4));
                                 DecoStats.STRUCT_PLACE_NS.addAndGet(System.nanoTime() - var29);
                                 LOG.log(Level.SEVERE, "[ff-verify] MISMATCH: expected throw at chunk " + var3 + "," + var4 + " dist=" + dist + " depSize=" + ffCtx.depSize() + " — call SUCCEEDED (would have been wrongly skipped)");
                                 DecoStats.STRUCT_FF_MISMATCH.incrementAndGet();
                              } catch (Throwable varVer) {
                                 DecoStats.STRUCT_PLACE_ABORT_NS.addAndGet(System.nanoTime() - var29);
                                 DecoStats.STRUCT_ABORT_N.incrementAndGet();
                                 String top = varVer.getStackTrace().length > 0 ? varVer.getStackTrace()[0].getClassName() : "";
                                 boolean origin = false;
                                 for (StackTraceElement se : varVer.getStackTrace()) {
                                    if (se.getClassName().endsWith("WorldGenRegion") && se.getMethodName().equals("getChunk")) { origin = true; break; }
                                    if (se.getMethodName().equals("postProcess")) { break; }
                                 }
                                 if (!origin) {
                                    LOG.log(Level.SEVERE, "[ff-verify] MISMATCH: throw origin not WorldGenRegion.getChunk at chunk " + var3 + "," + var4 + " top=" + top);
                                    DecoStats.STRUCT_FF_MISMATCH.incrementAndGet();
                                 }
                                 LOG.log(Level.INFO, "[ff-verify] ok chunk=" + var3 + "," + var4 + " dist=" + dist + " depSize=" + ffCtx.depSize() + " top=" + top);
                                 throw varVer;
                              }
                              DecoStats.STRUCT_FF_N.incrementAndGet();
                              continue;
                           }
                           DecoStats.STRUCT_FF_N.incrementAndGet();
                           // vanilla: the throw breaks the WHOLE structures loop
                           // (remaining pieces/structures skipped by the catch) —
                           // replicate by labeled break, minus the exception machinery.
                           ffAborted = true;
                           break outerStruct;
                        }
                        try {
                           var28.placeInChunk(region, var15, NMS_GEN, var35, var16, new ChunkPos(var3, var4));
                           DecoStats.STRUCT_PLACE_NS.addAndGet(System.nanoTime() - var29);
                        } catch (Throwable varAb) {
                           DecoStats.STRUCT_PLACE_ABORT_NS.addAndGet(System.nanoTime() - var29);
                           DecoStats.STRUCT_ABORT_N.incrementAndGet();
                           // cont-181 diag: why did the fast-fail not fire? log
                           // the first 3 aborts with the full qualification data.
                           if (FF_MODE > 0 && DecoStats.STRUCT_ABORT_N.get() <= 3) {
                              java.util.List<StructurePiece> pcs = var28.getPieces();
                              int inter = 0;
                              StructurePiece p0 = null;
                              for (StructurePiece p : pcs) {
                                 if (p.getBoundingBox().intersects(var16)) { inter++; if (p0 == null) p0 = p; }
                              }
                              String pn = p0 == null ? "none" : p0.getClass().getSimpleName();
                              int[] cc = ffClipCenter(var28, var16);
                              int d = cc == null ? -1 : Math.max(Math.abs(cc[0] - var3), Math.abs(cc[1] - var4));
                              String pred;
                              if (ffCtx == null || cc == null) {
                                 pred = "no-ctx/cc=null";
                              } else {
                                 try {
                                    Object req = d < ffCtx.depSize() ? ffCtx.deps().get(d) : null;
                                    Object ch;
                                    String cex = "";
                                    try {
                                       ch = ffCtx.cache().get(cc[0], cc[1]);
                                    } catch (Throwable t2) {
                                       ch = null;
                                       cex = " EXC=" + t2.getClass().getSimpleName() + ":" + t2.getMessage();
                                    }
                                    pred = "req=" + (req == null ? "null" : req.toString().replaceAll(".*\\$|.*status\\.", "")) + " chunk=" + (ch == null ? "null" : ch.getClass().getSimpleName()) + " intDist=" + (req == null ? -1 : (net.minecraft.world.level.chunk.status.ChunkStatus.BIOMES.isOrBefore((net.minecraft.world.level.chunk.status.ChunkStatus) req) ? 1 : 0)) + cex;
                                 } catch (Throwable t3) {
                                    pred = "predEXC=" + t3;
                                 }
                              }
                              LOG.log(Level.INFO, "[ff-diag] chunk=" + var3 + "," + var4 + " pieces=" + pcs.size() + " inter=" + inter + " p0=" + pn + " clipDist=" + d + " depSize=" + (ffCtx == null ? -1 : ffCtx.depSize()) + " [" + pred + "] exc=" + varAb.getClass().getSimpleName() + " top=" + (varAb.getStackTrace().length > 0 ? varAb.getStackTrace()[0].getClassName() : ""));
                              if (varAb instanceof net.minecraft.ReportedException re && DecoStats.STRUCT_ABORT_N.get() <= 2) {
                                 String det = re.getReport().getDetails();
                                 det = det.length() > 400 ? det.substring(0, 400) : det;
                                 LOG.log(Level.INFO, "[ff-diag] report: " + det.replace("\n", " ; "));
                              }
                           }
                           throw varAb;
                        }
                     }

                     var21++;
                     DecoStats.STRUCT_ITER.incrementAndGet();
                  }
               }

               // cont-181: on a fast-fail skip, vanilla's LOOP_NS timer never
               // fires (the exception skips the add) — mirror that exactly.
               if (!ffAborted) {
                  DecoStats.STRUCT_LOOP_NS.addAndGet(System.nanoTime() - var18);
               }
            } catch (Throwable var32) {
               long varC0 = System.nanoTime();
               LOG.log(Level.WARNING, "deco structures failed (chunk " + var3 + "," + var4 + ")", var32);
               DecoStats.STRUCT_CATCH_NS.addAndGet(System.nanoTime() - varC0);
            }

            DecoStats.STRUCT_FUNC_NS.addAndGet(System.nanoTime() - var5);
         }
      }
   }

   private static String structName(Structure var0) {
      String var1 = STRUCT_NAMES.get(var0);
      return var1 != null ? var1 : var0.toString();
   }

   private BoundingBox writableArea() {
      return writableAreaIn(this.reg());
   }

   private BoundingBox writableAreaIn(WorldGenRegion region) {
      // cont-184: VANILLA ChunkGenerator.getWritableArea — the CENTER chunk's
      // own 16x16, y from minY+1 (ChunkGenerator.java:526). The former 48x48
      // band let a piece clamped-center sit on the band edge; BiomeManager's
      // -2 shift then maps the biome query onto a dist-2 chunk whose ring cap
      // is structure_starts — BIOMES > structure_starts => unconditional
      // ReportedException (~64ms CrashReport) => the whole structures loop
      // aborts (50/window). With the 16x16 box the parent section is always
      // in {cx-1, cx} and the +1-quart corner stays in {cx-1, cx, cx+1}:
      // dist <= 1, BIOMES <= deps[1] => vanilla can NEVER throw here, and it
      // PLACES those pieces. Vanilla-exact box => aborts impossible + parity.
      ChunkPos var1 = region.getCenter();
      int var2 = var1.getMinBlockX();
      int var3 = var1.getMinBlockZ();
      return new BoundingBox(var2, region.getMinY() + 1, var3, var2 + 15, region.getMinY() + region.getHeight() - 1, var3 + 15);
   }

   private int PLAN_TOTAL() {
      String[][] var1 = PLAN;
      int var2 = 0;

      for (String[] var6 : var1) {
         var2 += var6.length;
      }

      return var2;
   }

   // cont-199 REVERT: per-thread (region,cx,cz)->ChunkAccess cache measured
   // apply 1.05 -> 2.53 ms/ch (leg 10.46 vs base 9.48) — the op stream
   // alternates chunks (patches straddle borders), so the ThreadLocal probe
   // + field traffic cost more than the getChunk lookup it replaced. The
   // BlockPos-alloc move (section path allocates nothing) STAYS.

   static boolean applyOpStatic(WorldGenRegion var0, int var1, int var2, int[] var3, int var4) {
      int var5 = var3[var4];
      int var6 = var3[var4 + 1];
      int var7 = var3[var4 + 2];
      int var8 = var3[var4 + 3];
      int var9 = var3[var4 + 4];
      int var10 = var3[var4 + 5];
      String[] var11 = STATES;
      if ((var9 & 32) != 0) {
         ChunkAccess var22 = var0.getChunk(var1 + var5 >> 4, var2 + var7 >> 4);
         var22.markPosForPostProcessing(new BlockPos(var1 + var5, var6, var2 + var7));
         return false;
      } else if (var8 >= 0 && var8 < var11.length) {
         BlockState[] var12 = STATE_FAST;
         BlockState var13 = var12 != null && var8 < var12.length ? var12[var8] : state(var11[var8]);
         if (var13 == null) {
            return false;
         } else {
            if ((var9 & 2) != 0) {
               try {
                  int var14 = var9 >> 2 & 3;
                  var13 = (BlockState)var13.trySetValue(RotatedPillarBlock.AXIS, AXES[var14]);
               } catch (Throwable var21) {
               }
            }

            if ((var9 & 2) == 0 && (var9 & 192) == 0 && var10 != 0) {
               try {
                  int var23 = var10 & 15;
                  if (var23 >= 1 && var23 <= 7) {
                     var13 = (BlockState)var13.trySetValue(BlockStateProperties.DISTANCE, var23);
                  }

                  if ((var10 & 16) != 0) {
                     var13 = (BlockState)var13.trySetValue(BlockStateProperties.WATERLOGGED, Boolean.TRUE);
                  }
               } catch (Throwable var20) {
               }
            }

            if ((var9 & 16) != 0) {
               // cont-199: the section fast-path needs no BlockPos — the
               // allocation moved into the region.setBlock branch below
               // (~1.4M allocs/window off the hot path). The chunk lookup
               // stays direct (cache REVERTED — see note above).
               ChunkAccess var26 = var0.getChunk(var1 + var5 >> 4, var2 + var7 >> 4);
               int var28 = var0.getSectionIndex(var6);
               if (var28 >= 0 && var28 < var26.getSectionsCount()) {
                  LevelChunkSection var29 = var26.getSection(var28);
                  var29.setBlockState(var1 + var5 & 15, var6 & 15, var2 + var7 & 15, var13, false);
                  return true;
               } else {
                  return false;
               }
            } else {
               BlockPos var24 = new BlockPos(var1 + var5, var6, var2 + var7);
               var0.setBlock(var24, var13, 2);
               if ((var9 & 64) != 0) {
                  try {
                     if (var0.getBlockEntity(var24) instanceof SpawnerBlockEntity var16) {
                        EntityType var17 = switch (var10 >> 8 & 0xFF) {
                           case 0 -> EntityTypes.SKELETON;
                           case 1, 2 -> EntityTypes.ZOMBIE;
                           case 3 -> EntityTypes.SPIDER;
                           default -> null;
                        };
                        if (var17 != null) {
                           var16.setEntityId(var17, RandomSource.create());
                        }
                     }
                  } catch (Throwable var19) {
                  }
               }

               if ((var9 & 128) != 0) {
                  try {
                     if (var0.getBlockEntity(var24) instanceof RandomizableContainer var27) {
                        var27.setLootTable(BuiltInLootTables.SIMPLE_DUNGEON, 0L);
                     }
                  } catch (Throwable var18) {
                  }
               }

               if ((var9 & 1) != 0) {
                  var0.scheduleTick(var24, var13.getBlock(), 0);
               }

               return true;
            }
         }
      } else {
         return false;
      }
   }

   private static BlockState state(String var0) {
      BlockState var1 = STATE_CACHE.get(var0);
      if (var1 != null) {
         return var1;
      } else {
         try {
            String var2 = var0;
            String var3 = null;
            int var4 = var0.indexOf(91);
            if (var4 >= 0 && var0.endsWith("]")) {
               var2 = var0.substring(0, var4);
               var3 = var0.substring(var4 + 1, var0.length() - 1);
            }

            String var5 = var2;
            Identifier var6 = Identifier.parse(var5);
            BlockState var7 = ((Block)((Reference)BuiltInRegistries.BLOCK.get(var6).orElseThrow(() -> new IllegalStateException("unknown block " + var5)))
                  .value())
               .defaultBlockState();
            if (var3 != null && !var3.isEmpty()) {
               for (String var11 : var3.split(",")) {
                  int var12 = var11.indexOf(61);
                  if (var12 > 0) {
                     String var13 = var11.substring(0, var12);
                     String var14 = var11.substring(var12 + 1);

                     for (Property var16 : var7.getProperties()) {
                        if (var16.getName().equals(var13)) {
                           var7 = setValue(var7, var16, var14);
                           break;
                        }
                     }
                  }
               }
            }

            STATE_CACHE.put(var0, var7);
            return var7;
         } catch (Throwable var17) {
            LOG.warning("deco: state parse failed '" + var0 + "': " + var17);
            STATE_CACHE.put(var0, null);
            return null;
         }
      }
   }

   private static BlockState setValue(BlockState var0, Property var1, String var2) {
      return (BlockState)var0.setValue(var1, (Comparable)var1.getValue(var2).orElse(null));
   }

   private static long chunkKey(int var0, int var1) {
      return (long)var0 << 32 | var1 & 4294967295L;
   }

   private Set<String> chunkBiomes(int var1, int var2) {
      long var3 = chunkKey(var1, var2);
      Set var5 = this.CHUNK_BIOMES.get(var3);
      if (var5 != null) {
         return var5;
      } else {
         Set var6 = POSSIBLE_BIOMES;
         HashSet<String> var22 = new HashSet<>();
         ChunkAccess var7 = this.reg().getChunk(var1, var2);
         ArrayList<Holder<Biome>> var8 = new ArrayList<>(8);

         for (LevelChunkSection var12 : var7.getSections()) {
            var8.clear();

            try {
               PalettedContainer var13 = (PalettedContainer)F_BIOMES.get(var12);
               Data var14 = var13.data;
               Palette var15 = (Palette)F_PALETTE.get(var14);
               int var16 = var15.getSize();

               for (int var17 = 0; var17 < var16; var17++) {
                  Object var18 = var15.valueFor(var17);
                  Holder var19 = var18 instanceof Holder var20 ? var20 : (Holder)var18;
                  var8.add(var19);
               }
            } catch (Throwable var21) {
               var12.getBiomes().getAll(var8::add);
            }

            for (Holder var24 : var8) {
               String var25 = this.biomeKey((Biome)var24.value());
               if (var6 == null || var6.contains(var25)) {
                  var22.add(var25);
               }
            }
         }

         if (this.CHUNK_BIOMES.size() > 128) {
            this.CHUNK_BIOMES.clear();
         }

         this.CHUNK_BIOMES.put(var3, var22);
         return var22;
      }
   }

   private String[] regionBiomes(int var1, int var2) {
      TreeSet<String> var3 = new TreeSet<>();

      for (int var4 = -1; var4 <= 1; var4++) {
         for (int var5 = -1; var5 <= 1; var5++) {
            var3.addAll(this.chunkBiomes(var1 + var4, var2 + var5));
         }
      }

      return var3.toArray(new String[0]);
   }

   private String biomeKey(Biome var1) {
      String var2 = this.BIOME_KEY_CACHE.get(var1);
      if (var2 != null) {
         return var2;
      } else {
         String var3 = this.reg().registryAccess().lookupOrThrow(Registries.BIOME).getKey(var1).toString();
         this.BIOME_KEY_CACHE.put(var1, var3);
         return var3;
      }
   }

   public int height(int var1, int var2, int var3) {
      DecoStats.UP_HEIGHT.incrementAndGet();
      if (var1 >= 0 && var1 < DecoStats.UP_H_TY.length) {
         DecoStats.UP_H_TY[var1].incrementAndGet();
      }

      if (var1 != 0 && var1 != 2) {
         return this.scanHeight(TYPES[var1], var2, var3);
      } else {
         ChunkAccess var4 = this.reg().getChunk(var2 >> 4, var3 >> 4);
         return var4.getHeight(TYPES[var1], var2 & 15, var3 & 15) + 1;
      }
   }

   private int scanHeight(Types var1, int var2, int var3) {
      int var4 = this.reg().getMaxY() - 1;
      int var5 = this.reg().getMinY();

      for (int var6 = var4; var6 >= var5; var6--) {
         BlockState var7 = this.reg().getBlockState(new BlockPos(var2, var6, var3));

         boolean var8 = switch (var1) {
            case WORLD_SURFACE, WORLD_SURFACE_WG -> !var7.isAir();
            case OCEAN_FLOOR, MOTION_BLOCKING -> var7.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) || !var7.getFluidState().isEmpty();
            case OCEAN_FLOOR_WG -> var7.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP);
            case MOTION_BLOCKING_NO_LEAVES -> var7.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) && !var7.is(BlockTags.LEAVES) || !var7.getFluidState().isEmpty();
            default -> throw new MatchException(null, null);
         };
         if (var8) {
            return var6 + 1;
         }
      }

      return var5;
   }

   public int freezeChecks(int var1, int var2) {
      DecoStats.UP_FREEZE.incrementAndGet();
      WorldGenRegion var3 = this.reg();
      int var4 = var3.getHeight(Types.MOTION_BLOCKING, var1, var2);
      BlockPos var5 = new BlockPos(var1, var4, var2);
      BlockPos var6 = var5.below();
      Biome var7 = (Biome)var3.getBiome(var5).value();
      byte var8 = 0;
      if (var7.shouldFreeze(var3, var6, false)) {
         var3.setBlock(var6, Blocks.ICE.defaultBlockState(), 2);
         var8 |= 1;
      }

      if (var7.shouldSnow(var3, var5)) {
         var3.setBlock(var5, Blocks.SNOW.defaultBlockState(), 2);
         var8 |= 2;
         BlockState var9 = var3.getBlockState(var6);
         if (var9.hasProperty(BlockStateProperties.SNOWY)) {
            var3.setBlock(var6, (BlockState)var9.setValue(BlockStateProperties.SNOWY, Boolean.TRUE), 2);
            var8 |= 4;
         }
      }

      return var8 | var4 + 4096 << 3;
   }

   private static long biomeCap(Biome var0) {
      synchronized (BIOME_CAPS) {
         Long var2 = BIOME_CAPS.get(var0);
         if (var2 != null) {
            return var2;
         } else {
            long var3;
            try {
               float var5 = var0.climateSettings.temperature();
               boolean var6 = var0.hasPrecipitation();
               if (var5 < 0.15F) {
                  var3 = var6 ? 3L : 1L;
               } else {
                  var3 = 0L;
               }
            } catch (Throwable var8) {
               var3 = 3L;
            }

            BIOME_CAPS.put(var0, var3);
            return var3;
         }
      }
   }

   // ------------------------------------------------------------------
   // cont-172: batched biome climates for the NATIVE freeze verdicts —
   // ONE crossing per unique-name batch instead of 256 live-region column
   // evaluations. Each name resolves through the block/biome registries
   // (same Identifier.parse pattern as tagMembers); the climate triple
   // (base temperature, temperatureModifier==FROZEN, hasPrecipitation) is
   // static per biome id and cached per name. NaN temperature = the name
   // could not be resolved (the native lane bails to the bridge).
   // ------------------------------------------------------------------
   private static final Map<String, float[]> FREEZE_CLIMATES = new ConcurrentHashMap<>();

   public float[] freezeClimates(String[] var0) {
      float[] var1 = new float[var0.length * 3];

      for (int var2 = 0; var2 < var0.length; var2++) {
         float[] var3 = (float[])FREEZE_CLIMATES.get(var0[var2]);
         if (var3 == null) {
            try {
               Biome var4 = (Biome)this.reg().registryAccess().lookupOrThrow(Registries.BIOME).getValue(Identifier.parse(var0[var2]));
               if (var4 == null) {
                  var3 = new float[]{Float.NaN, 0.0F, 0.0F};
               } else {
                  var3 = new float[]{var4.climateSettings.temperature(), (float)(var4.climateSettings.temperatureModifier() == Biome.TemperatureModifier.FROZEN ? 1 : 0), (float)(var4.hasPrecipitation() ? 1 : 0)};
               }
            } catch (Throwable var6) {
               var3 = new float[]{Float.NaN, 0.0F, 0.0F};
            }

            FREEZE_CLIMATES.put(var0[var2], var3);
         }

         var1[var2 * 3] = var3[0];
         var1[var2 * 3 + 1] = var3[1];
         var1[var2 * 3 + 2] = var3[2];
      }

      return var1;
   }

   // cont-172 freeze v2: the LIVE MOTION_BLOCKING heightmap for the native
   // freeze verdicts — ONE crossing per freeze run (256 getFirstAvailable
   // reads against the same heightmap object the bridge batch reads; the
   // native verdicts then run with zero further Java work). +1 semantics =
   // getFirstAvailable (the first air y above the top block), exactly what
   // freezeChecksBatch evaluates.
   public int[] freezeHeights(int var1, int var2) {
      ChunkAccess var3 = this.reg().getChunk(var1, var2);
      Heightmap var4 = (Heightmap)var3.heightmaps.get(Types.MOTION_BLOCKING);
      int[] var5 = new int[256];

      for (int var6 = 0; var6 < 256; var6++) {
         var5[var6] = var4.getFirstAvailable(var6 & 15, var6 >> 4);
      }

      return var5;
   }

   public int[] freezeChecksBatch(int var1, int var2) {
      long var3 = System.nanoTime();

      int[] var31;
      try {
         int[] var5 = new int[256];
         WorldGenRegion var6 = this.reg();
         int var7 = var6.getSeaLevel();
         long var8 = Long.MIN_VALUE;
         Heightmap var10 = null;
         Object var11 = null;

         for (int var12 = 0; var12 < 256; var12++) {
            int var13 = var1 + (var12 & 15);
            int var14 = var2 + (var12 >> 4);
            int var15 = var13 >> 4;
            int var16 = var14 >> 4;
            long var17 = (long)var15 << 32 | var16 & 4294967295L;
            if (var17 != var8) {
               var11 = var6.getChunk(var15, var16);
               var10 = (Heightmap)((ChunkAccess)var11).heightmaps.get(Types.MOTION_BLOCKING);
               var8 = var17;
            }

            int var19 = var10 != null ? var10.getFirstAvailable(var13 & 15, var14 & 15) : var6.getHeight(Types.MOTION_BLOCKING, var13, var14);
            BlockPos var20 = new BlockPos(var13, var19, var14);
            Biome var21 = (Biome)var6.getBiome(var20).value();
            long var22 = biomeCap(var21);
            if (var22 == 0L) {
               DecoStats.UP_FREEZE.incrementAndGet();
               var5[var12] = 32768;
            } else {
               DecoStats.UP_FREEZE.incrementAndGet();
               BlockPos var24 = var20.below();
               byte var25 = 0;
               if (var21.shouldFreeze(var6, var24, false)) {
                  var6.setBlock(var24, Blocks.ICE.defaultBlockState(), 2);
                  var25 |= 1;
               }

               if (var21.shouldSnow(var6, var20)) {
                  var6.setBlock(var20, Blocks.SNOW.defaultBlockState(), 2);
                  var25 |= 2;
                  BlockState var26 = var6.getBlockState(var24);
                  if (var26.hasProperty(BlockStateProperties.SNOWY)) {
                     var6.setBlock(var24, (BlockState)var26.setValue(BlockStateProperties.SNOWY, Boolean.TRUE), 2);
                     var25 |= 4;
                  }
               }

               var5[var12] = var25 | var19 + 4096 << 3;
            }
         }

         var31 = var5;
      } finally {
         DecoStats.FREEZE_TOTAL.addAndGet(System.nanoTime() - var3);
         DecoStats.FREEZE_CALLS.incrementAndGet();
      }

      return var31;
   }

   public boolean stateIs(int var1, int var2, int var3, String[] var4) {
      DecoStats.UP_STATE_IS.incrementAndGet();
      BlockState var5 = this.reg().getBlockState(new BlockPos(var1, var2, var3));
      String var6 = BuiltInRegistries.BLOCK.getKey(var5.getBlock()).toString();

      for (String var10 : var4) {
         if (var6.equals(var10)) {
            return true;
         }
      }

      return false;
   }

   public boolean fluidIs(int var1, int var2, int var3, String[] var4) {
      DecoStats.UP_FLUID_IS.incrementAndGet();
      BlockState var5 = this.reg().getBlockState(new BlockPos(var1, var2, var3));
      String var6 = BuiltInRegistries.FLUID.getKey(var5.getFluidState().getType()).toString();

      for (String var10 : var4) {
         if (var6.equals(var10)) {
            return true;
         }
      }

      return false;
   }

   public boolean isAir(int var1, int var2, int var3) {
      DecoStats.UP_IS_AIR.incrementAndGet();
      return this.reg().getBlockState(new BlockPos(var1, var2, var3)).isAir();
   }

   public boolean nameIsSolid(String var1) {
      long varN0 = System.nanoTime();
      try {
         BlockState var2 = state(var1);
         return var2 != null && var2.isSolid();
      } finally {
         DecoStats.UP_SOLID_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public boolean tagIs(int var1, int var2, int var3, String var4) {
      long varN0 = System.nanoTime();
      try {
         BlockState var5 = this.reg().getBlockState(new BlockPos(var1, var2, var3));
         return var5.is(TagKey.create(Registries.BLOCK, Identifier.parse(var4)));
      } finally {
         DecoStats.UP_TAG_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public String[] tagMembers(String var1) {
      TagKey var2 = TagKey.create(Registries.BLOCK, Identifier.parse(var1));
      ArrayList<String> var3 = new ArrayList<>(48);

      for (Block var5 : BuiltInRegistries.BLOCK) {
         if (var5.defaultBlockState().is(var2)) {
            var3.add(BuiltInRegistries.BLOCK.getKey(var5).toString());
         }
      }

      return var3.toArray(new String[0]);
   }

   public String stateName(int var1, int var2, int var3) {
      long varN0 = System.nanoTime();
      try {
         BlockState var4 = this.reg().getBlockState(new BlockPos(var1, var2, var3));
         return BuiltInRegistries.BLOCK.getKey(var4.getBlock()).toString();
      } finally {
         DecoStats.UP_NAME_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public String stateFull(int var1, int var2, int var3) {
      long varN0 = System.nanoTime();
      try {
         return stateFullString(this.reg().getBlockState(new BlockPos(var1, var2, var3)));
      } finally {
         DecoStats.UP_NAME_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   // cont-176: the exact stateFull string for a BlockState, cached per state.
   // The snap palette appends one string per palette entry per section build
   // (bulk), so the native lane's per-block stateFull upcalls become local
   // palette reads. Byte-identical to the old stateFull() body by
   // construction: same iteration order, same toString() calls.
   static String stateFullString(BlockState var0) {
      String var1 = STATE_FULL.get(var0);
      if (var1 == null) {
         StringBuilder var2 = new StringBuilder(BuiltInRegistries.BLOCK.getKey(var0.getBlock()).toString());
         Collection<Property<?>> var3 = var0.getProperties();
         if (!var3.isEmpty()) {
            var2.append('[');
            boolean var4 = true;

            for (Property<?> var6 : var3) {
               if (!var4) {
                  var2.append(',');
               }

               var4 = false;
               var2.append(var6.getName()).append('=').append(var0.getValue(var6).toString());
            }

            var2.append(']');
         }

         var1 = var2.toString();
         STATE_FULL.putIfAbsent(var0, var1);
      }

      return var1;
   }

   public boolean isSolidRender(int var1, int var2, int var3) {
      long varN0 = System.nanoTime();
      try {
         BlockState var4 = this.reg().getBlockState(new BlockPos(var1, var2, var3));
         return var4.isSolidRender();
      } finally {
         DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public boolean isReplaceable(int var1, int var2, int var3) {
      DecoStats.UP_OTHER.incrementAndGet();
      long varN0 = System.nanoTime();
      try {
         return this.reg().getBlockState(new BlockPos(var1, var2, var3)).is(BlockTags.REPLACEABLE);
      } finally {
         DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public boolean isSolid(int var1, int var2, int var3) {
      DecoStats.UP_OTHER.incrementAndGet();
      long varN0 = System.nanoTime();
      try {
         return this.reg().getBlockState(new BlockPos(var1, var2, var3)).isSolid();
      } finally {
         DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public boolean hasSturdyFace(int var1, int var2, int var3, int var4) {
      DecoStats.UP_OTHER.incrementAndGet();
      long varN0 = System.nanoTime();
      try {
         return this.reg().getBlockState(new BlockPos(var1, var2, var3)).isFaceSturdy(this.reg(), new BlockPos(var1, var2, var3), DIRS[var4]);
      } finally {
         DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public boolean wouldSurvive(String var1, int var2, int var3, int var4) {
      DecoStats.UP_CAN_SURVIVE.incrementAndGet();
      long varN0 = System.nanoTime();
      try {
         BlockState var5 = state(var1);
         boolean var6 = var5 != null && var5.canSurvive(this.reg(), new BlockPos(var2, var3, var4));
         if (SURVIVE_HIST_ON) {
            BlockState var7 = this.reg().getBlockState(new BlockPos(var2, var3 - 1, var4));
            DecoStats.surviveSample(var1, var6, BuiltInRegistries.BLOCK.getKey(var7.getBlock()).toString());
         }

         return var6;
      } finally {
         DecoStats.UP_SURVIVE_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public boolean biomeHasFeature(int var1, int var2, int var3, String var4) {
      DecoStats.UP_OTHER.incrementAndGet();
      DecoStats.UP_BIOFT.incrementAndGet();
      long varN0 = System.nanoTime();
      try {
         Holder var5 = this.reg().getBiomeManager().getBiome(new BlockPos(var1, var2, var3));
         String var6 = this.biomeKey((Biome)var5.value());
         if (System.getenv("CRUS_BIOMECHK") != null
            && DecoStats.UP_OTHER.get() < 200000L
            && (var6.endsWith("test_a") || var6.endsWith("test_b"))
            && DecoStats.BIOMECHK_LOG.incrementAndGet() <= 8L) {
            LOG.info("[biomechk-java] (" + var1 + "," + var2 + "," + var3 + ") biome=" + var6 + " minSecY=" + this.reg().getMinSectionY());
         }

         if (var1 == 1615 && var3 == 1612 || var1 == 1612 && var3 == 1665 || var1 == 1612 && var3 == 1673) {
            LOG.info("[f1trace] biomeHasFeature " + var4 + " (" + var1 + "," + var2 + "," + var3 + ") biome=" + var6);
         }

         Map var7 = BIOME_FEATURES;
         if (var7 == null) {
            return false;
         } else {
            Set var8 = (Set)var7.get(var6);
            return var8 != null && var8.contains(var4);
         }
      } finally {
         DecoStats.UP_BIOME_NS.addAndGet(System.nanoTime() - varN0);
      }
   }

   public boolean outsideBuildHeight(int var1) {
      return var1 < this.reg().getMinY() || var1 >= this.reg().getMaxY();
   }

   private static DecoDriver.StateMeta stateMeta(BlockState var0) {
      DecoDriver.StateMeta var1 = STATE_META.get(var0);
      if (var1 == null) {
         String var2 = BuiltInRegistries.BLOCK.getKey(var0.getBlock()).toString();
         var1 = new DecoDriver.StateMeta(stateFlags(var0), var2);
         STATE_META.putIfAbsent(var0, var1);
      }

      return var1;
   }

   private static int stateFlags(BlockState var0) {
      short var1 = 0;
      if (var0.isAir()) {
         var1 |= 1;
      }

      if (var0.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP)) {
         var1 |= 2;
      }

      if (!var0.getFluidState().isEmpty()) {
         var1 |= 4;
         if (var0.getFluidState().is(Fluids.WATER)) {
            var1 |= 1024;
         }

         if (var0.getFluidState().is(Fluids.LAVA)) {
            var1 |= 2048;
         }
      }

      if (var0.is(BlockTags.LEAVES)) {
         var1 |= 8;
      }

      if (var0.is(BlockTags.REPLACEABLE)) {
         var1 |= 16;
      }

      if (var0.isSolid()) {
         var1 |= 32;
      }

      if (var0.isSolidRender()) {
         var1 |= 64;
      }

      if (var0.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.NORTH)) {
         var1 |= 128;
      }

      if (var0.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.SOUTH)) {
         var1 |= 256;
      }

      if (var0.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.EAST)) {
         var1 |= 512;
      }

      if (var0.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.WEST)) {
         var1 |= 4096;
      }

      if (var0.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)) {
         var1 |= 8192;
      }

      if (var0.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.DOWN)) {
         var1 |= 16384;
      }

      // cont-172: the only free bit of the short flag word — the Java-side
      // cached isCollisionShapeFullBlock (SnowLayerBlock.canSurvive
      // isFaceFull(collision, UP) clause for the NATIVE freeze verdicts).
      if (var0.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
         var1 |= 32768;
      }

      return var1;
   }

   public int[] decoHeightmaps(int var1, int var2) {
      DecoStats.SNAP_HM.incrementAndGet();
      ChunkAccess var3 = this.reg().getChunk(var1, var2);
      int[] var4 = new int[512];

      for (byte var5 = 0; var5 <= 2; var5 += 2) {
         int var6 = var5 / 2 * 256;

         for (int var7 = 0; var7 < 16; var7++) {
            for (int var8 = 0; var8 < 16; var8++) {
               var4[var6 + var7 * 16 + var8] = var3.getHeight(TYPES[var5], var8, var7) + 1;
            }
         }
      }

      return var4;
   }

   public byte[] decoSnapSection(int var1, int var2, int var3) {
      long var4 = System.nanoTime();
      DecoStats.SNAP_SECTIONS.incrementAndGet();

      ByteBuffer var6 = null;
      byte[] var7;
      try {
         var6 = this.decoSnapSection0(var1, var2, var3);
         var7 = var6 == null ? null : var6.array();
      } finally {
         DecoStats.SNAP_SECTION_NS.addAndGet(System.nanoTime() - var4);
      }

      // cont-235: hash only [0, position()) — the snapBuf backing array carries
      // stale bytes beyond the payload; hashing the full array would flake.
      int varPos = var6 == null ? -1 : var6.position();
      long varH = -1L;
      if (var6 != null) {
         java.util.zip.CRC32 varC = new java.util.zip.CRC32();
         varC.update(var6.array(), 0, varPos);
         varH = varC.getValue();
      }

      DecoStats.diagLine("snap " + var1 + " " + var2 + " " + var3 + " len=" + varPos + " h=" + varH);
      return var7;
   }

   static long snapHash(byte[] var0) {
      java.util.zip.CRC32 var1 = new java.util.zip.CRC32();
      var1.update(var0);
      return var1.getValue();
   }

   public byte[] decoSnapSectionRange(int var1, int var2, int var3, int var4) {
      long var5 = System.nanoTime();
      DecoStats.SNAP_SECTIONS.incrementAndGet();

      byte[] var13;
      try {
         ByteBuffer var7 = RANGE_BUF.get();
         if (var7.capacity() < 49152) {
            var7 = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
            RANGE_BUF.set(var7);
         }

         var7.clear();

         for (int var8 = 0; var8 < var4; var8++) {
            ByteBuffer var9 = this.decoSnapSection0(var1, var2, var3 + var8);
            if (var9 == null) {
               var7.putInt(0);
            } else {
               DecoStats.SNAP_SECTION_BLOCKS.incrementAndGet();
               var7.putInt(var9.position());
               var7.put(var9.array(), 0, var9.position());
            }
         }

         var13 = Arrays.copyOf(var7.array(), var7.position());
      } finally {
         DecoStats.SNAP_SECTION_NS.addAndGet(System.nanoTime() - var5);
      }

      DecoStats.diagLine("snapr " + var1 + " " + var2 + " " + var3 + " n=" + var4 + " len=" + var13.length + " h=" + snapHash(var13));
      return var13;
   }

   // cont-221: biome-ONLY section payload for the native quart lane —
   // [secY][bioBits(-1 = absent)][palLen][pal u16 x n][rawLen][raw longs]
   // [namesLen][u16 len + utf8 x n]. The native quart fallback resolves from
   // the SAME live-region biome container the bioft upcall would read —
   // verdict-identical by construction, ~200B wire cost vs the ~1-2KB full
   // section (the cont-220 post-mortem: full-section fetches cost more than
   // the upcalls they replaced; a biome-only payload flips the trade).
   public byte[] decoSnapBiome0(int var1, int var2, int var3) {
      ChunkAccess var4 = this.reg().getChunk(var1, var2);
      int var5 = var3 - this.reg().getMinSectionY();
      ByteBuffer var6 = snapBuf(1024);
      var6.putInt(var3);
      if (var5 < 0 || var5 >= var4.getSectionsCount()) {
         var6.putInt(-1);
         return Arrays.copyOf(var6.array(), var6.position());
      }

      LevelChunkSection var7 = var4.getSection(var5);
      try {
         PalettedContainer var30 = (PalettedContainer)F_BIOMES.get(var7);
         Data var31 = var30.data;
         BitStorage var32 = (BitStorage)F_STORAGE.get(var31);
         Palette var33 = (Palette)F_PALETTE.get(var31);
         int var34 = var32.getBits();
         long[] var35 = var32.getRaw();
         int var36 = var33.getSize();
         var6.putInt(var34);
         var6.putInt(var36);
         ArrayList<String> var22 = new ArrayList<>();
         HashMap var23 = new HashMap();

         for (int var24 = 0; var24 < var36; var24++) {
            Object var25 = var33.valueFor(var24);
            Holder var26;
            if (var25 instanceof Holder var27) {
               var26 = var27;
            } else {
               Holder var28 = (Holder)var25;
               var26 = var28;
            }

            String var43 = this.biomeKey((Biome)var26.value());
            Integer var44 = (Integer)var23.get(var43);
            if (var44 == null) {
               var44 = var22.size();
               var23.put(var43, var44);
               var22.add(var43);
            }

            var6.putShort((short)var44.intValue());
         }

         var6.putInt(var35.length);
         copyLongs(var6, var35);
         var6.putInt(var22.size());

         for (String var40 : var22) {
            byte[] var42 = var40.getBytes(StandardCharsets.UTF_8);
            var6.putShort((short)var42.length);
            var6.put(var42);
         }

         return Arrays.copyOf(var6.array(), var6.position());
      } catch (Throwable var29) {
         LOG.warning("deco snap: biome0 " + var1 + "," + var2 + "," + var3 + " failed: " + var29);
         return null;
      }
   }

   private static void copyLongs(ByteBuffer var0, long[] var1) {
      if (U != null && var0.hasArray()) {
         U.copyMemory(var1, L_BASE, var0.array(), B_BASE + var0.arrayOffset() + var0.position(), var1.length * 8L);
         var0.position(var0.position() + var1.length * 8);
      } else {
         var0.asLongBuffer().put(var1);
         var0.position(var0.position() + var1.length * 8);
      }
   }

   private static ByteBuffer snapBuf(int var0) {
      ByteBuffer var1 = SNAP_BUF.get();
      if (var1.capacity() < var0) {
         var1 = ByteBuffer.allocate(Math.max(var0, var1.capacity() * 2)).order(ByteOrder.LITTLE_ENDIAN);
         SNAP_BUF.set(var1);
      }

      var1.clear();
      return var1;
   }

   private ByteBuffer decoSnapSection0(int var1, int var2, int var3) {
      // cont-210: ring-2 getChunkNow fallback tried and ОТБРОШЕНО (A16b):
      // 5x5 widening left the residue upcalls unchanged (12753 — the
      // positions' ring-2 chunks are genuinely unloaded during deco) and
      // the wall moved within noise. Region-bounded loader restored.
      ChunkAccess var4 = this.reg().getChunk(var1, var2);
      int var5 = var3 - this.reg().getMinSectionY();
      ByteBuffer var6 = snapBuf(16384);
      var6.putInt(var3);
      DecoStats.diagLine("snap0 " + var1 + " " + var3 + " " + var2);
      if (var5 >= 0 && var5 < var4.getSectionsCount()) {
         LevelChunkSection var7 = var4.getSection(var5);
         ArrayList<String> var8 = new ArrayList<>();
         ArrayList<String> var8b = new ArrayList<>();
         HashMap var9 = new HashMap();
         PalettedContainer var10 = var7.getStates();

         try {
            Data var11 = var10.data;
            BitStorage var12 = (BitStorage)F_STORAGE.get(var11);
            Palette var13 = (Palette)F_PALETTE.get(var11);
            int var14 = var12.getBits();
            if (var14 == 0 && ((BlockState)var13.valueFor(0)).isAir()) {
               var6.putInt(0);
               var6.putInt(1);
               var6.putShort((short)0);
               var6.putShort((short)1);
               var6.putInt(0);
               var8.add("minecraft:air");
               var8b.add("minecraft:air");
            } else {
               long[] var15 = var12.getRaw();
               int var16 = var13.getSize();
               var6.putInt(var14);
               var6.putInt(var16);

               for (int var17 = 0; var17 < var16; var17++) {
                  BlockState var18 = (BlockState)var13.valueFor(var17);
                  DecoDriver.StateMeta var19 = stateMeta(var18);
                  String var20 = var19.key();
                  Integer var21 = (Integer)var9.get(var20);
                  if (var21 == null) {
                     var21 = var8.size();
                     var9.put(var20, var21);
                     var8.add(var20);
                  }

                  var6.putShort((short)var21.intValue());
                  var6.putShort((short)var19.flags());
                  var8b.add(stateFullString(var18));
               }

               var6.putInt(var15.length);
               copyLongs(var6, var15);
            }

            PalettedContainer var30 = (PalettedContainer)F_BIOMES.get(var7);
            Data var31 = var30.data;
            BitStorage var32 = (BitStorage)F_STORAGE.get(var31);
            Palette var33 = (Palette)F_PALETTE.get(var31);
            int var34 = var32.getBits();
            long[] var35 = var32.getRaw();
            int var36 = var33.getSize();
            var6.putInt(var34);
            var6.putInt(var36);
            ArrayList<String> var22 = new ArrayList<>();
            HashMap var23 = new HashMap();

            for (int var24 = 0; var24 < var36; var24++) {
               Object var25 = var33.valueFor(var24);
               Holder var26;
               if (var25 instanceof Holder var27) {
                  var26 = var27;
               } else {
                  Holder var28 = (Holder)var25;
                  var26 = var28;
               }

               String var43 = this.biomeKey((Biome)var26.value());
               Integer var44 = (Integer)var23.get(var43);
               if (var44 == null) {
                  var44 = var22.size();
                  var23.put(var43, var44);
                  var22.add(var43);
               }

               var6.putShort((short)var44.intValue());
            }

            var6.putInt(var35.length);
            copyLongs(var6, var35);
            var6.putInt(var8.size());

            for (String var39 : var8) {
               byte[] var41 = var39.getBytes(StandardCharsets.UTF_8);
               var6.putShort((short)var41.length);
               var6.put(var41);
            }

            var6.putInt(var22.size());

            for (String var40 : var22) {
               byte[] var42 = var40.getBytes(StandardCharsets.UTF_8);
               var6.putShort((short)var42.length);
               var6.put(var42);
            }

            // cont-176: trailing per-STATE full-string palette — one exact
            // stateFull string per BLOCK palette entry (same count/order as
            // the (nameIdx, flags) entries above; the cell unpack indexes
            // both). Strictly appended: v1 parsers tolerate the trailing
            // bytes, a missing block (old jar) degrades the native lane to
            // the stateFull upcall (legacy semantics).
            var6.putInt(var8b.size());

            for (String var47 : var8b) {
               byte[] var48 = var47.getBytes(StandardCharsets.UTF_8);
               var6.putShort((short)var48.length);
               var6.put(var48);
            }

            return var6;
         } catch (Throwable var29) {
            LOG.warning("deco snap: section " + var1 + "," + var2 + "," + var3 + " failed: " + var29);
            return null;
         }
      } else {
         var6.putInt(-1);
         return var6;
      }
   }

   static {
      for (int var0 = 0; var0 < 6; var0++) {
         DIRS[var0] = Direction.from3DDataValue(var0);
      }

      LOG = Logger.getLogger("CrusstyGen");
      OPS_BUF = new ThreadLocal<>();
      DROP_BUF = new ThreadLocal<>();
      RUNS_BUF = new ThreadLocal<>();
      PER_RUN_BUF = new ThreadLocal<>();
      META_BUF = new ThreadLocal<>();
      S1_SUBBATCH = !"0".equals(System.getenv("CRUS_S1_SUBBATCH"));
      S1_BATCH_BROKEN = false;
      DELEGATE_HOLDER = new ConcurrentHashMap<>();
      DELEGATE_MISSING = ConcurrentHashMap.newKeySet();
      CACHE_MODE = cacheModeEnv();
      DECO_CACHE = new ConcurrentHashMap<>();
      SKIP_RING = skipRing();
      FIRST_LOGGED = false;
      FLAGS_SENT = false;
      STRUCT_NAMES = Map.of();
      BIOME_CAPS = new IdentityHashMap<>();
      SURVIVE_HIST_ON = System.getenv("CRUS_SURVIVE_HIST") != null;

      try {
         F_STORAGE = Data.class.getDeclaredField("storage");
         F_STORAGE.setAccessible(true);
         F_PALETTE = Data.class.getDeclaredField("palette");
         F_PALETTE.setAccessible(true);
         F_BIOMES = LevelChunkSection.class.getDeclaredField("biomes");
         F_BIOMES.setAccessible(true);
      } catch (Throwable var7) {
         throw new ExceptionInInitializerError(var7);
      }

      STATE_META = new ConcurrentHashMap<>();
      STATE_FULL = new ConcurrentHashMap<>();
      RANGE_BUF = ThreadLocal.withInitial(() -> ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN));
      Unsafe var8 = null;
      long var1 = 0L;
      long var3 = 0L;

      try {
         Field var5 = Unsafe.class.getDeclaredField("theUnsafe");
         var5.setAccessible(true);
         var8 = (Unsafe)var5.get(null);
         var1 = var8.arrayBaseOffset(long[].class);
         var3 = var8.arrayBaseOffset(byte[].class);
      } catch (Throwable var6) {
         var8 = null;
      }

      U = var8;
      L_BASE = var1;
      B_BASE = var3;
      SNAP_BUF = ThreadLocal.withInitial(() -> ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN));
   }

   private static final class CachedDeco {
      final ArrayList<Object> timeline = new ArrayList<>();
      volatile int opsTotal;
   }

   private static final class DelegRec {
      final String name;
      final int step;
      final int gid;

      DelegRec(String var1, int var2, int var3) {
         this.name = var1;
         this.step = var2;
         this.gid = var3;
      }
   }

   private record StateMeta(int flags, String key) {
   }
}
