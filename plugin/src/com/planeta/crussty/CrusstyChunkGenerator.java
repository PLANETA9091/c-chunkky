package com.planeta.crussty;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Enumeration;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Logger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;
import org.bukkit.generator.ChunkGenerator.ChunkData;
import sun.misc.Unsafe;

public final class CrusstyChunkGenerator extends ChunkGenerator {
   private static final Set<Long> CTX = ConcurrentHashMap.newKeySet();
   private static final Map<Long, ReentrantLock> LOCKS = new ConcurrentHashMap<>();
   private static final int ARRAY_SIZE = 98304;
   private static final int MARK_CAP = 65536;
   private final ThreadLocal<short[]> buf = ThreadLocal.withInitial(() -> new short[98304]);
   private static final ThreadLocal<long[]> MARK_BUF = ThreadLocal.withInitial(() -> new long[65536]);
   private static final boolean DIRECT_ENABLED = "1".equals(System.getenv("CRUS_DIRECT"));
   private static final int DIRECT_RING = directEnv("CRUS_DIRECT_RING", 1);
   private static final int DIRECT_MAX = directEnv("CRUS_DIRECT_MAX", 1280);
   private static final boolean PREWARM_ONLY = !"0".equals(System.getenv("CRUS_PREWARM_ONLY"));
   // cont-198: env-tunable (CRUS_DIRECT_QUEUE_CAP, default 1024). The 256 cap
   // bit at WN=23: the prewarm enqueue loop broke at 256-deep (queued>=256),
   // leaving ~380 of the 676 targets never enqueued — every honest window
   // since cont-163 ran with ~204 live demand fills inflating the TERRAIN
   // wave 3x (fill_skip=372 was a CONSTANT across legs).
   private static final int DIRECT_QUEUE_CAP = directEnv("CRUS_DIRECT_QUEUE_CAP", 1024);
   private static final Map<String, CrusstyChunkGenerator> DIRECT_INSTANCES = new ConcurrentHashMap<>();
   static final AtomicLong DIRECT_HITS = new AtomicLong();
   static final AtomicLong DIRECT_LIVE = new AtomicLong();
   static final AtomicLong DIRECT_BATCH_FILLS = new AtomicLong();
   private final ConcurrentHashMap<Long, CrusstyChunkGenerator.CachedFill> directCache = new ConcurrentHashMap<>();
   private final ConcurrentHashMap<Long, Boolean> directBusy = new ConcurrentHashMap<>();
   private final ConcurrentHashMap<Long, Boolean> directServed = new ConcurrentHashMap<>();
   private final ArrayDeque<Long> directOrder = new ArrayDeque<>();
   private final Object directOrderLock = new Object();
   private final ConcurrentLinkedQueue<long[]> directQueue = new ConcurrentLinkedQueue<>();
   private final AtomicInteger directQueued = new AtomicInteger();
   private volatile Thread directThread;
   private volatile boolean directFailed;
   private WorldInfo directWorldInfo;
   private CrusstyChunkGenerator.CtxPool directPool;
   private static final Map<String, CrusstyChunkGenerator.PackData> PACK_CACHE = new ConcurrentHashMap<>();
   private static final boolean DP_NATIVE = !"0".equals(System.getenv("CRUS_DP_NATIVE"));
   private static final Map<CrusstyChunkGenerator.WorldKey, CrusstyChunkGenerator.CtxPool> POOLS = new ConcurrentHashMap<>();
   private static final Map<String, Integer> SEA_CACHE = new ConcurrentHashMap<>();
   // cont-195: the ctx pool IS the native-chain concurrency ceiling — the
   // honest window's fillconc showed mean=1.72/max=2 (= the pool size exactly;
   // the TERRAIN wave runs 5.3 CPU-s of fill work at only ~41% of the machine
   // because at most 2 (fill->surface->carve) chains can hold a ctx at once).
   // CRUS_CTX_POOL=N overrides (min 2); the default stays max(2, cores).
   // Memory: each extra ctx = one pack engine + biome/deco state (native,
   // off-heap, tens of MB) — 4-6 fits the 2G heap comfortably.
   private static final int POOL_SIZE = Math.max(2,
      directEnv("CRUS_CTX_POOL", Runtime.getRuntime().availableProcessors()));
   private static final int DECO_POOL_SIZE = 2;
   private static final boolean DECO_SHARED_POOL = "1".equals(System.getenv("CRUS_DECO_SHARED_POOL"));
   private static volatile boolean NATIVE_SURFACE = false;
   private static final Object SURFACE_RETRY_LOCK = new Object();
   private static volatile boolean surfaceRetried;
   // cont-186: noise-stage takeover. shouldGenerateNoise()=true routes the
   // Paper chunk-system fillFromNoise -> generateNoise = the native fill263
   // (noise+surface+hood+carvers — the engine proven bit-exact in the bridge
   // regime). Two prerequisites: (a) the surface handshake must SUCCEED so
   // NATIVE_SURFACE=true arms surface263 on the pool ctxs and skips the
   // vanilla surface stage (else vanilla surface re-ran on top of the native
   // fill — the noise1 divergence); (b) the beard ring must see the same
   // structure pieces the vanilla Beardifier sees at noise status (blocking
   // neighbor load, BEARD_BLOCK). Default OFF = the parity state (vanilla
   // Java noise+surface, the 16.14 ms/ch baseline).
   private static final boolean TAKEOVER_NOISE = "1".equals(System.getenv("CRUS_NOISE_TAKEOVER"));
   // cont-186: the beard neighbor load. getChunkAtIfLoadedImmediately misses
   // pieces when the referenced chunk is not resident yet (the takeover
   // burst: ring chunks mid-generation — the noise1 "smaller region ring").
   // The vanilla Beardifier reads neighbors through the generation region
   // cache which the dep graph guarantees at STRUCTURE_STARTS; replicate the
   // same guarantee with the blocking ServerChunkCache.getChunk(x, z,
   // STRUCTURE_STARTS, true). Default = the takeover flag; CRUS_BEARD_BLOCK
   // overrides.
   private static final boolean BEARD_BLOCK = TAKEOVER_NOISE
      || "1".equals(System.getenv("CRUS_BEARD_BLOCK"));
   private static final boolean NATIVE_CARVERS;
   private static final boolean CARVE_IN_FILL;
   private static volatile boolean NATIVE_DECO;
   private static volatile CrusstyChunkGenerator.CtxPool DECO_POOL;
   private final ConcurrentHashMap<Long, int[]> heightCache = new ConcurrentHashMap<>();
   private static final int PACK_FORMAT;
   private static final int FILL_MARGIN_LIGHT;
   private static volatile long FILL_MARGIN_SKIPPED;
   private static final int DIRECT_BATCH;
   private static volatile boolean bulkBroken;
   private static volatile boolean bulkReady;
   private static final Object BULK_LOCK;
   private static Method mGetSectionsAcc;
   private static Method mFillState;
   private static Method mDefaultBlockState;
   private static Method mGetAndSetUnch;
   private static Method mSpecialPred;
   private static Method mSetRawData;
   private static Method mGetRawData;
   private static Method mTickingAdd;
   private static Method mTickingListClear;
   private static Field fNonEmpty;
   private static Field fTickingBlock;
   private static Field fTickingFluid;
   private static Field fSpecial;
   private static Field fTickingList;
   // cont-203 A9 prebuilt-sections cache: the tickingBlocks field is a plain
   // settable field — the serve swaps a PREBUILT list (same class, same
   // contents) instead of running mTickingAdd per ticking index (water
   // sections = thousands of reflective adds per chunk at serve).
   private static MethodHandle mhTickingListSet;
   private static java.lang.reflect.Constructor<?> tickListCtor;
   private static Field fIsOpaque;
   private static Field fChunkHeightmaps;
   private static MethodHandle mhBulkStatesGet;
   private static MethodHandle mhPalDataSet;
   private static MethodHandle mhNonEmptySet;
   private static MethodHandle mhTickingBlockSet;
   private static MethodHandle mhTickingFluidSet;
   private static MethodHandle mhSpecialSet;
   private static MethodHandle mhTickingListGet;
   private static MethodHandle mhChunkHmapsGet;
   private static MethodHandle mhIsOpaqueGet;
   private static final ConcurrentHashMap<Field, MethodHandle> HGET_REPAIR;
   private static final Set<Field> HGET_REPAIR_FAILED;
   private static final Unsafe UNSAFE;
   private static final boolean TEST_BREAK_UNREFLECT;
   private static Constructor<?> ctorPal;
   private static boolean ctorPalPreset;
   private static Object sectionStrategyField;
   private static Object bulkRegistryObj;
   private static Object[] sectionStatesById;
   private static BlockData[] bdataById;
   private static boolean[] matAir;
   private static boolean[] matTicking;
   private static boolean[] matFluidTicking;
   private static boolean[] matSpecial;
   private static final Map<Object, boolean[]> opaqueCache;
   public static volatile String bulkFailReason;
   // cont-170 PACK lane: Rust emits per-section palette/words + heightmap
   // words; layoutBulk's 4x4096 scans and rebuildHeightmaps' column scans
   // collapse to reflection assembly. Kill-switch: CRUS_PACK=0.
   // cont-170: OPT-IN (CRUS_PACK=1). The Rust pack lane is parity-verified
   // (verifyChunk + HMAP-MISMATCH=0) and collapses layout to 0.04ms/ch, but
   // on the 2-core box the burst wave wall regresses ~3ms/ch (JIT/deopt
   // interaction with the deco paths: workers +1.8 CPU-s, deco +36% per
   // chunk). The FIXED layoutBulk (short-overflow fix below) is equally
   // cheap (0.26ms/ch) and faster end-to-end, so it stays the default lane.
   private static final boolean PACK_ON = "1".equals(System.getenv("CRUS_PACK"));
   private static final boolean PACK_HMAP = !"0".equals(System.getenv("CRUS_PACK_HMAP"));
   private static final ThreadLocal<CrusstyChunkGenerator.PackScratch> PACK_SCRATCH =
      ThreadLocal.withInitial(CrusstyChunkGenerator.PackScratch::new);
   private static final java.util.concurrent.atomic.AtomicLong HMAP_MISMATCH =
      new java.util.concurrent.atomic.AtomicLong();
   public static volatile String swapFail;
   static volatile boolean swapProbed;
   static volatile boolean carveSwapOk;
   private static volatile boolean carveSwapBroken;
   private static volatile Class<?> cachedChunkDataClass;
   private static Field bulkFieldStates;
   private static Field fPalData;
   private static Constructor<?> ctorData;
   private static Object cfgSingleton;
   private static Object cfgLinear;
   private static Object cfgGlobal;
   private static Object globalPaletteObj;
   private static int globalBits;
   private static int airGlobalId;
   private static int[] globalIdById;
   private static Object airState;
   private static Method mPalCreate;
   private static boolean mPalCreate263;
   private static Object factorySingleton;
   private static Object factoryLinear;
   private static Integer singletonBits;
   private static Integer linearBits;
   private static Constructor<?> ctorSimpleBit;
   private static Constructor<?> ctorZeroBit;
   private static final Object[] valuesScratch;
   private static int[] palIdxScratch;
   private static final AtomicLong CHUNKS_SEEN;
   private static volatile boolean beardBroken;
   private static volatile boolean beardReady;
   private static final Object BEARD_LOCK;
   private static final AtomicInteger BEARD_FAILURES;
   private static final int BEARD_MAX_FAILURES = 8;
   private static final ThreadLocal<int[]> BEARD_BUF;
   private static final int[] BEARD_EMPTY;
   private static final boolean BEARD_ENABLED;
   private static Class<?> cChunkPos;
   private static Class<?> cStructureStart;
   private static Class<?> cStructurePiece;
   private static Class<?> cPoolPiece;
   private static Class<?> cBoundingBox;
   private static Class<?> cJunction;
   private static Class<?> cStructure;
   private static Class<?> cChunkStatus;
   private static Method mWorldHandle;
   private static Method mWorldChunkSource;
   private static Method mGetHandle;
   private static Method mGetChunkSource;
   private static Method mGetChunkAtIfLoaded;
   private static Method mGetChunkFull;
   private static Method mGetAllRefs;
   private static Method mGetStartForStructure;
   private static Method mTerrainAdapt;
   private static Method mStartGetPieces;
   private static Method mStartIsValid;
   private static Method mPieceGetBox;
   private static Method mPieceIsClose;
   private static Method mPoolGetElement;
   private static Method mElementProjection;
   private static Method mPoolGetDelta;
   private static Method mBoxMinX;
   private static Method mBoxMinY;
   private static Method mBoxMinZ;
   private static Method mBoxMaxX;
   private static Method mBoxMaxY;
   private static Method mBoxMaxZ;
   private static Method mJGetSX;
   private static Method mJGetGY;
   private static Method mJGetSZ;
   private static Method mGetJunctions;
   private static Constructor<?> ctorChunkPos;
   private static final int[] EMPTY_BEARD;
   private static final Object BRIDGE_LOCK;
   private static volatile boolean bridgeReady;
   private static volatile boolean bridgeBroken;
   private static Field weakChunkField;
   private static Method markMethod;
   private static Constructor<?> blockPosCtor;
   private static final Logger LOG;

   private static int directEnv(String var0, int var1) {
      String var2 = System.getenv(var0);
      if (var2 != null && !var2.isBlank()) {
         try {
            return Integer.parseInt(var2.trim());
         } catch (NumberFormatException var4) {
            return var1;
         }
      } else {
         return var1;
      }
   }

   private static long directKey(int var0, int var1) {
      return (long)var0 << 32 ^ var1 & 4294967295L;
   }

   private static boolean beardHasPieces(int[] var0) {
      return var0.length >= 2 && (var0[0] != 0 || var0[1] != 0);
   }

   private void directMarkServed(int var1, int var2) {
      if (this.directServed.size() > 4096) {
         this.directServed.clear();
      }

      this.directServed.put(directKey(var1, var2), Boolean.TRUE);
   }

   private void directEvictFifo() {
      Long var1;
      synchronized (this.directOrderLock) {
         var1 = this.directOrder.pollFirst();
      }

      if (var1 != null) {
         this.directCache.remove(var1);
      }
   }

   public static boolean directWarmRect(String var0, int var1, int var2, int var3, long var4) {
      if (!DIRECT_ENABLED) {
         return false;
      } else {
         CrusstyChunkGenerator var6 = DIRECT_INSTANCES.get(var0);
         if (var6 != null && !var6.directFailed && var6.directWorldInfo != null && var6.directPool != null) {
            var6.ensureDirectDriver(var6.directWorldInfo, var6.directPool);
            int var7 = DIRECT_RING;

            for (int var8 = -var7; var8 <= var3 + var7; var8++) {
               for (int var9 = -var7; var9 <= var3 + var7; var9++) {
                  int var10 = var1 + var9;
                  int var11 = var2 + var8;
                  Long var12 = directKey(var10, var11);
                  if (!var6.directServed.containsKey(var12) && !var6.directCache.containsKey(var12) && !var6.directBusy.containsKey(var12)) {
                     if (var6.directQueued.get() >= DIRECT_QUEUE_CAP) {
                        break;
                     }

                     if (var6.directCache.size() >= DIRECT_MAX) {
                        var6.directEvictFifo();
                     }

                     var6.directQueued.incrementAndGet();
                     var6.directQueue.offer(new long[]{var10, var11});
                  }
               }
            }

            long var14 = System.nanoTime() + var4 * 1000000L;
            int var15 = (var3 + 1) * (var3 + 1);

            while (System.nanoTime() < var14) {
               int var16 = 0;

               for (int var17 = 0; var17 <= var3; var17++) {
                  for (int var13 = 0; var13 <= var3; var13++) {
                     if (var6.directCache.containsKey(directKey(var1 + var13, var2 + var17))) {
                        var16++;
                     }
                  }
               }

               if (var16 >= var15) {
                  return true;
               }

               LockSupport.parkNanos(2000000L);
            }

            return false;
         } else {
            return false;
         }
      }
   }

   public static String directPrewarmAsync(String var0, int var1, int var2, int var3, long var4) {
      Thread var6 = new Thread(() -> {
         try {
            boolean var6x = directWarmRect(var0, var1, var2, var3, var4);
            LOG.info("[CrusstyGen] prewarm rect[" + var1 + ".." + (var1 + var3) + "," + (var2 + var3) + "] full=" + var6x);
         } catch (Throwable var7) {
            LOG.warning("[CrusstyGen] prewarm failed: " + var7);
         }
      }, "crussty-prewarm");
      var6.setDaemon(true);
      var6.start();
      return "prewarm started rect[" + var1 + ".." + (var1 + var3) + "," + var2 + ".." + (var2 + var3) + "]";
   }

   public static String directPrewarmStat(String var0) {
      CrusstyChunkGenerator var1 = DIRECT_INSTANCES.get(var0);
      return var1 == null
         ? "queued=0 busy=0 cache=0 served=0 hit=0 live=0 batchfills=0 world=absent"
         : "queued="
            + var1.directQueued.get()
            + " busy="
            + var1.directBusy.size()
            + " cache="
            + var1.directCache.size()
            + " served="
            + var1.directServed.size()
            + " hit="
            + DIRECT_HITS.get()
            + " live="
            + DIRECT_LIVE.get()
            + " batchfills="
            + DIRECT_BATCH_FILLS.get();
   }

   public boolean shouldGenerateNoise() {
      // cont-186 (Paper 26.3 bytecode truth, CustomChunkGenerator/NoiseBasedChunkGenerator):
      // under the bukkit.yml pin the terrain lambda runs
      //   if (shouldGenerateNoise) doFill();          // VANILLA Java noise
      //   if (wrapper != null) fillFromNoise(chunk);   // OUR generateNoise — UNCONDITIONAL
      // So shouldGenerateNoise=true gives DOUBLE noise compute (doFill + our
      // fill overwriting it — the noise1 TERRAIN 7296ms and the nt2 7655ms).
      // The takeover's fill comes from the unconditional fillFromNoise; this
      // flag MUST stay false so doFill is skipped. The takeover is armed by
      // the bukkit.yml pin itself (NT=1 in the harness). Without the pin this
      // flag is irrelevant (no wrapper, no fillFromNoise — the vanilla path).
      return false;
   }

   public boolean shouldGenerateSurface() {
      return !NATIVE_SURFACE;
   }

   public boolean shouldGenerateBedrock() {
      return true;
   }

   public boolean shouldGenerateCaves() {
      return !NATIVE_CARVERS;
   }

   static boolean carveInFill() {
      return CARVE_IN_FILL;
   }

   public void generateCaves(WorldInfo var1, Random var2, int var3, int var4, ChunkData var5) {
      if (NATIVE_CARVERS && !CARVE_IN_FILL) {
         try {
            Object var6 = var5.getClass().getMethod("getHandle").invoke(var5);
            Class.forName("com.planeta.crussty.CarverDriver")
               .getMethod("carveNative", Class.forName("net.minecraft.world.level.chunk.ChunkAccess"), int.class, int.class)
               .invoke(null, var6, var3, var4);
         } catch (Throwable var7) {
            Logger.getLogger("CrusstyGen").warning("native carve (generateCaves) failed: " + var7);
         }
      }
   }

   static Object[] bulkStatesById() {
      initBulk();
      return sectionStatesById;
   }

   public boolean shouldGenerateDecorations() {
      return !NATIVE_DECO;
   }

   static long decoAcquire(ReentrantLock[] var0) {
      CrusstyChunkGenerator.CtxPool var1 = DECO_POOL;
      return var1 == null ? 0L : var1.acquire(var0);
   }

   // cont-213: non-blocking "is any deco ctx lock free" probe for the FIFO
   // deco queue drain loop — a worker pops a queued chunk job only when the
   // pool has a free ctx, so executors never park inside decoAcquire holding
   // a popped job. Momentary races are benign (the executor's own decoAcquire
   // handles a lost race with its blocking lock, same wait as today).
   static boolean decoAnyFree() {
      CrusstyChunkGenerator.CtxPool var0 = DECO_POOL;
      if (var0 == null) {
         return false;
      } else {
         ReentrantLock[] var1 = var0.locks;
         for (ReentrantLock var5 : var1) {
            if (!var5.isLocked()) {
               return true;
            }
         }

         return false;
      }
   }

   static void decoRelease(ReentrantLock[] var0) {
      if (var0[0] != null) {
         var0[0].unlock();
      }
   }

   public boolean shouldGenerateStructures() {
      return true;
   }

   public boolean shouldGenerateMobs() {
      return true;
   }

   public int getBaseHeight(WorldInfo var1, Random var2, int var3, int var4, HeightMap var5) {
      short var6;
      if (var5 != HeightMap.WORLD_SURFACE_WG && var5 != HeightMap.WORLD_SURFACE) {
         if (var5 != HeightMap.OCEAN_FLOOR_WG && var5 != HeightMap.OCEAN_FLOOR) {
            return super.getBaseHeight(var1, var2, var3, var4, var5);
         }

         var6 = 256;
      } else {
         var6 = 0;
      }

      int var7 = var3 >> 4;
      int var8 = var4 >> 4;
      long var9 = (long)var7 << 32 | var8 & 4294967295L;
      if (this.heightCache.size() > 65536) {
         this.heightCache.clear();
      }

      int[] var11 = this.heightCache.computeIfAbsent(var9, var4x -> this.computeColumnHeights(var1, var7, var8));
      int var12 = var11[var6 + ((var4 & 15) << 4 | var3 & 15)];
      return var12 < 0 ? var1.getMinHeight() : var1.getMinHeight() + var12 + 1;
   }

   private int[] computeColumnHeights(WorldInfo var1, int var2, int var3) {
      long var4 = var1.getSeed();
      int var6 = var1.getMinHeight();
      int var7 = var1.getMaxHeight() - var1.getMinHeight();
      CrusstyChunkGenerator.CtxPool var8 = poolFor(var1, var4, var6, var7);
      short[] var9 = this.buf.get();
      var8.heightsLock.lock();

      try {
         ChunkGenNative.fill(var8.heightsCtx, var2, var3, var9);
      } finally {
         var8.heightsLock.unlock();
      }

      int[] var10 = new int[512];
      Arrays.fill(var10, -1);
      Material[] var11 = GenStats.MATERIALS;

      for (int var12 = 0; var12 < 256; var12++) {
         for (int var13 = var7 - 1; var13 >= 0; var13--) {
            short var14 = var9[(var13 << 8) + var12];
            if (var14 != 0) {
               var10[var12] = var13;
               Material var15 = var14 < var11.length ? var11[var14] : null;
               if (var15 != null && var15.isSolid()) {
                  var10[256 + var12] = var13;
                  break;
               }
            }
         }
      }

      return var10;
   }

   static CrusstyChunkGenerator.CtxPool poolFor(WorldInfo var0, long var1, int var3, int var4) {
      return poolForNamed(var0.getName(), var1, var3, var4);
   }

   static CrusstyChunkGenerator.CtxPool poolForNamed(String var0, long var1, int var3, int var4) {
      int var5 = resolveSeaLevel(var0);
      CrusstyChunkGenerator.PackData var6 = packDataFor(var0);
      CrusstyChunkGenerator.WorldKey var7 = new CrusstyChunkGenerator.WorldKey(var1, var5, var6 == null ? 0 : var6.hash());
      return POOLS.computeIfAbsent(
         var7,
         var6x -> {
            Logger.getLogger("CrusstyGen")
               .info(
                  "ctx pool: seed="
                     + var1
                     + " sea="
                     + var5
                     + " packs="
                     + (var6 == null ? "none (embedded vanilla)" : var6.paths().length + " assets hash=" + var6.hash())
               );
            return new CrusstyChunkGenerator.CtxPool(POOL_SIZE, var1, var3, var4, var5, var6);
         }
      );
   }

   static long firstCtx(CrusstyChunkGenerator.CtxPool var0) {
      return var0.firstCtx();
   }

   private static CrusstyChunkGenerator.PackData packDataFor(WorldInfo var0) {
      return packDataFor(var0.getName());
   }

   private static CrusstyChunkGenerator.PackData packDataFor(String var0) {
      return !DP_NATIVE ? null : PACK_CACHE.computeIfAbsent(var0, var0x -> extractPackData(var0x));
   }

   // cont-186: per-world pack-asset biome climate table (biome id ->
   // [temperature, frozen?1:0]) parsed straight from the datapack
   // worldgen/biome JSONs the ctx pool already loads. The surface handshake
   // needs every ctx biome name resolved; the world biome registry lacks the
   // 95 datapack biomes at boot (the noise1 "unresolved: 95"), so the pack
   // JSONs are the deterministic source for them. The registry remains the
   // first source (it is authoritative when complete); this table only fills
   // the gaps.
   private static final Map<String, Map<String, float[]>> PACK_BIOME_TEMPS = new ConcurrentHashMap<>();

   static Map<String, float[]> packBiomeTemps(String var0) {
      if (var0 == null || !DP_NATIVE) {
         return null;
      }

      return PACK_BIOME_TEMPS.computeIfAbsent(var0, var0x -> {
         HashMap<String, float[]> var1 = new HashMap<>();
         CrusstyChunkGenerator.PackData var2 = packDataFor(var0x);
         if (var2 != null) {
            for (int var3 = 0; var3 < var2.paths().length; var3++) {
               String var4 = var2.paths()[var3];
               int var5 = var4.indexOf("/worldgen/biome/");
               if (var5 >= 0 && var4.endsWith(".json")) {
                  String var6 = var4.substring(0, var5) + ":" + var4.substring(var5 + "/worldgen/biome/".length(), var4.length() - 5);
                  try {
                     String var7 = new String(var2.blobs()[var3], StandardCharsets.UTF_8);
                     float var8 = topLevelFloat(var7, "temperature");
                     boolean var9 = "frozen".equals(topLevelString(var7, "temperature_modifier"));
                     if (!Float.isNaN(var8)) {
                        var1.put(var6, new float[]{var8, var9 ? 1.0f : 0.0f});
                     }
                  } catch (Throwable var10) {
                     Logger.getLogger("CrusstyGen").warning("pack biome temps: " + var6 + " parse failed: " + var10);
                  }
               }
            }
         }

         Logger.getLogger("CrusstyGen").info("pack biome climate table: " + var1.size() + " biomes from datapack assets");
         return var1;
      });
   }

   // top-level JSON number for `key` (brace-depth scan; biome JSONs keep
   // temperature/temperature_modifier at the object root).
   private static float topLevelFloat(String var0, String var1) {
      int[] var2 = topLevelValueSpan(var0, var1);
      if (var2 == null) {
         return Float.NaN;
      }

      try {
         return Float.parseFloat(var0.substring(var2[0], var2[1]).trim());
      } catch (Throwable var3) {
         return Float.NaN;
      }
   }

   private static String topLevelString(String var0, String var1) {
      int[] var2 = topLevelValueSpan(var0, var1);
      return var2 == null ? null : var0.substring(var2[0], var2[1]).trim();
   }

   private static int[] topLevelValueSpan(String var0, String var1) {
      String var2 = "\"" + var1 + "\"";
      int var3 = 0;
      int var4 = var0.length();

      while ((var3 = var0.indexOf(var2, var3)) >= 0) {
         int var5 = var0.indexOf(":", var3 + var2.length());
         if (var5 < 0) {
            return null;
         }

         var5++;
         while (var5 < var4 && (var0.charAt(var5) == ' ' || var0.charAt(var5) == '\t')) {
            var5++;
         }

         if (var5 >= var4) {
            return null;
         }

         int var6;
         if (var0.charAt(var5) == '"') {
            var6 = var0.indexOf(34, var5 + 1);
            while (var6 > 0 && var0.charAt(var6 - 1) == '\\') {
               var6 = var0.indexOf(34, var6 + 1);
            }

            if (var6 < 0) {
               return null;
            }

            return new int[]{var5 + 1, var6};
         }

         var6 = var5;
         while (var6 < var4 && ",}]\n\r".indexOf(var0.charAt(var6)) < 0) {
            var6++;
         }

         return new int[]{var5, var6};
      }

      return null;
   }

   private static CrusstyChunkGenerator.PackData extractPackData(String var0) {
      File var1;
      try {
         var1 = new File(Bukkit.getWorldContainer(), var0);
      } catch (Throwable var22) {
         return null;
      }

      File var2 = new File(var1, "datapacks");
      if (!var2.isDirectory()) {
         return null;
      } else {
         File[] var3 = var2.listFiles();
         if (var3 != null && var3.length != 0) {
            Arrays.sort(var3, Comparator.comparing(File::getName));
            TreeMap<String, byte[]> var4 = new TreeMap<>();

            try {
               for (File var8 : var3) {
                  if (!var8.getName().startsWith("disabled_")) {
                     if (!var8.isFile() || !var8.getName().endsWith(".zip") && !var8.getName().endsWith(".dpz")) {
                        if (var8.isDirectory()) {
                           Path var33 = var8.toPath();
                           List<String> var34 = activeOverlaysDir(var33);
                           TreeMap<String, byte[]> var35 = new TreeMap<>();

                           try (Stream<Path> var36 = Files.walk(var33)) {
                              var36.filter(var0x -> Files.isRegularFile(var0x)).sorted().forEach(var2x -> {
                                 String var3x = var33.relativize(var2x).toString().replace('\\', '/');
                                 String var4x = packRel(var3x);
                                 if (var4x != null) {
                                    try {
                                       var35.put(var4x, Files.readAllBytes(var2x));
                                    } catch (IOException var6) {
                                    }
                                 }
                              });
                           }

                           for (String var41 : var34) {
                              Path var45 = var33.resolve(var41);
                              if (Files.isDirectory(var45)) {
                                 try (Stream<Path> var47 = Files.walk(var45)) {
                                    var47.filter(var0x -> Files.isRegularFile(var0x)).sorted().forEach(var3x -> {
                                       String var4x = var45.relativize(var3x).toString().replace('\\', '/');
                                       String var5 = var41 + "/" + var4x;
                                       String var6 = packRel(var5);
                                       if (var6 != null) {
                                          try {
                                             var35.put(var6, Files.readAllBytes(var3x));
                                          } catch (IOException var8x) {
                                          }
                                       }
                                    });
                                 }
                              }
                           }

                           for (Map.Entry<String, byte[]> var42 : var35.entrySet()) {
                              var4.put(var42.getKey(), var42.getValue());
                           }
                        }
                     } else {
                        try (ZipFile var9 = new ZipFile(var8)) {
                           ArrayList<ZipEntry> var10 = Collections.list((Enumeration<ZipEntry>)var9.entries());
                           var10.sort(Comparator.comparing(ZipEntry::getName));
                           List<String> var11 = activeOverlays(var9, var10);
                           TreeMap<String, byte[]> var12 = new TreeMap<>();

                           for (ZipEntry var14 : var10) {
                              if (!var14.isDirectory()) {
                                 String var15 = packRel(var14.getName());
                                 if (var15 != null) {
                                    var12.put(var15, var9.getInputStream(var14).readAllBytes());
                                 }
                              }
                           }

                           for (String var43 : var11) {
                              String var46 = var43 + "/data/";

                              for (ZipEntry var17 : var10) {
                                 if (!var17.isDirectory() && var17.getName().startsWith(var46)) {
                                    String var18 = packRel(var17.getName().substring(var43.length() + 1));
                                    if (var18 != null) {
                                       var12.put(var18, var9.getInputStream(var17).readAllBytes());
                                    }
                                 }
                              }
                           }

                           for (Map.Entry<String, byte[]> var44 : var12.entrySet()) {
                              var4.put(var44.getKey(), var44.getValue());
                           }
                        }
                     }
                  }
               }
            } catch (Throwable var26) {
               Logger.getLogger("CrusstyGen").warning("datapack asset scan failed; embedded vanilla in use: " + var26);
               return null;
            }

            if (var4.isEmpty()) {
               return null;
            } else {
               String[] var27 = var4.keySet().toArray(new String[0]);
               byte[][] var28 = new byte[var27.length][];

               for (int var29 = 0; var29 < var27.length; var29++) {
                  var28[var29] = (byte[])var4.get(var27[var29]);
               }

               int var30 = 0;

               for (int var32 = 0; var32 < var27.length; var32++) {
                  var30 = 31 * var30 + var27[var32].hashCode();
                  var30 = 31 * var30 + var28[var32].length;
               }

               Logger.getLogger("CrusstyGen").info("datapack worldgen assets: " + var27.length + " files from " + var2);
               return new CrusstyChunkGenerator.PackData(var27, var28, var30);
            }
         } else {
            return null;
         }
      }
   }

   private static String packRel(String var0) {
      if (var0.startsWith("data/") && var0.endsWith(".json")) {
         String var1 = var0.substring("data/".length());
         boolean var2 = var1.contains("/worldgen/noise_settings/")
            || var1.contains("/worldgen/density_function/")
            || var1.contains("/worldgen/noise/")
            || var1.contains("/worldgen/biome/")
            || var1.contains("/worldgen/configured_feature/")
            || var1.contains("/worldgen/placed_feature/")
            || var1.contains("/worldgen/configured_carver/")
            || var1.contains("/tags/block/")
            || var1.endsWith("/dimension/overworld.json");
         return var2 ? var1 : null;
      } else {
         return null;
      }
   }

   private static List<String> activeOverlays(ZipFile var0, List<? extends ZipEntry> var1) {
      ArrayList var2 = new ArrayList();

      try {
         for (ZipEntry var4 : var1) {
            if (var4.getName().equals("pack.mcmeta")) {
               String var5 = new String(var0.getInputStream(var4).readAllBytes(), StandardCharsets.UTF_8);
               return parseOverlays(var5, var2);
            }
         }
      } catch (Throwable var6) {
      }

      return var2;
   }

   private static List<String> activeOverlaysDir(Path var0) {
      ArrayList var1 = new ArrayList();

      try {
         Path var2 = var0.resolve("pack.mcmeta");
         if (Files.isRegularFile(var2)) {
            String var3 = Files.readString(var2);
            return parseOverlays(var3, var1);
         }
      } catch (Throwable var4) {
      }

      return var1;
   }

   private static List<String> parseOverlays(String var0, List<String> var1) {
      try {
         CrusstyChunkGenerator.JsonScanner var2 = new CrusstyChunkGenerator.JsonScanner(var0);
         int var3 = var2.findKey("overlays");
         if (var3 < 0) {
            return var1;
         }

         int var4 = var2.findKeyFrom("entries", var3);
         if (var4 < 0) {
            return var1;
         }

         int var5 = var2.indexOfNonWs(var4 + 9);
         if (var5 < 0 || var2.charAt(var5) != ':') {
            return var1;
         }

         var5 = var2.indexOfNonWs(var5 + 1);
         if (var5 < 0 || var2.charAt(var5) != '[') {
            return var1;
         }

         int var6 = 0;
         int var7 = 0;
         Integer var8 = null;
         Integer var9 = null;
         String var10 = null;
         String var11 = null;
         StringBuilder var12 = new StringBuilder();
         int var13 = var2.indexOfNonWs(var5 + 1);

         while (var13 >= 0 && var13 < var2.len()) {
            char var14 = var2.charAt(var13);
            if (var14 == '"') {
               int var22 = var2.findStringEnd(var13);
               if (var22 < 0) {
                  break;
               }

               var12.setLength(0);
               var12.append(var2.slice(var13 + 1, var22 - 1));
               var13 = var22;
               if (var11 == null) {
                  var11 = var12.toString();
               } else if ("directory".equals(var11)) {
                  var10 = var12.toString();
               }
            } else if (var14 == '{') {
               var6++;
               var11 = null;
               var8 = null;
               var9 = null;
               var10 = null;
               var13++;
            } else if (var14 == '}') {
               if (var6 == 0) {
                  break;
               }

               if (--var6 == 0) {
                  if (var10 != null && var8 != null && var9 != null && PACK_FORMAT >= var8 && PACK_FORMAT <= var9) {
                     var1.add(var10);
                  }

                  var11 = null;
                  var8 = null;
                  var9 = null;
                  var10 = null;
               }

               var13++;
            } else if (var14 == '[') {
               var7++;
               var13++;
            } else if (var14 == ']') {
               if (var7 > 0) {
                  var7--;
               }

               var13++;
            } else if (var14 == ':') {
               var13++;
            } else if (var14 == ',') {
               if (var7 == 0) {
                  var11 = null;
               }

               var13++;
            } else if (!Character.isDigit(var14) && var14 != '-' && var14 != '+') {
               var13++;
            } else {
               int var15 = var13;

               while (var15 < var2.len() && (Character.isDigit(var2.charAt(var15)) || "+-".indexOf(var2.charAt(var15)) >= 0)) {
                  var15++;
               }

               Integer var16 = null;

               try {
                  var16 = Integer.parseInt(var2.slice(var13, var15));
               } catch (NumberFormatException var19) {
               }

               if (var16 != null && var11 != null) {
                  switch (var11) {
                     case "min_format":
                        if (var8 == null) {
                           var8 = var16;
                        }
                        break;
                     case "max_format":
                        if (var9 == null) {
                           var9 = var16;
                        }
                        break;
                     case "formats":
                        if (var8 == null) {
                           var8 = var16;
                        } else if (var9 == null) {
                           var9 = var16;
                        }
                  }
               }

               var13 = var15;
            }
         }
      } catch (Throwable var20) {
         Logger.getLogger("CrusstyGen").warning("pack.mcmeta overlay parse failed (root data/ only): " + var20);
      }

      return var1;
   }

   static void onWorldLoad(World var0) {
      try {
         long var1 = var0.getSeed();
         int var16 = var0.getMinHeight();
         int var4 = var0.getMaxHeight() - var0.getMinHeight();
         CrusstyChunkGenerator.CtxPool var5 = poolForNamed(var0.getName(), var1, var16, var4);
         setupSurface(var5, var0);
         setupDeco(var5, var0);
         setupOre(var5, var0);

         try {
            var0.getPopulators().add(new BlockPopulator() {
               public void populate(WorldInfo var1, Random var2, int var3, int var4x, LimitedRegion var5x) {
                  GenStats.noteDeco(var3, var4x);
               }
            });
         } catch (Throwable var14) {
            Logger.getLogger("CrusstyGen").warning("deco marker registration failed (window deco counters stay empty): " + var14);
         }

         if (NATIVE_CARVERS && !"world_the_end".equals(var0.getName())) {
            if (CARVE_IN_FILL) {
               try {
                  ChunkGenNative.carverSetEnabled(0L, true);
               } catch (Throwable var13) {
                  Logger.getLogger("CrusstyGen").warning("carverSetEnabled failed (legacy lane stays): " + var13);
               }
            } else {
               try {
                  Class var6 = Class.forName("com.planeta.crussty.CarverDriver");
                  var6.getMethod("setup", World.class, long.class).invoke(null, var0, var1);
               } catch (Throwable var12) {
                  Logger.getLogger("CrusstyGen").warning("native carvers setup failed (vanilla carvers stay): " + var12);
               }
            }
         }

         if ("1".equals(System.getenv("CRUS_LIGHT_DIVERT"))) {
            try {
               Class var17 = Class.forName("com.planeta.crussty.LightDivert");
               var17.getMethod("setup", World.class).invoke(null, var0);
            } catch (Throwable var11) {
               Logger.getLogger("CrusstyGen").warning("light divert setup failed (full light stays): " + var11);
            }
         }

         String[] var18 = ChunkGenNative.ctxBiomeNames(var5.firstCtx());
         if (var18 == null) {
            Logger.getLogger("CrusstyGen").info("world '" + var0.getName() + "': no native biome source (vanilla biomes stay)");
            return;
         }

         int var7 = var4 / 16;
         int var8 = var16 / 4;
         CrusstyChunkGenerator.CrusstyFiller var9 = (var1x, var3x, var4x, var5x) -> {
            long var6x = System.nanoTime();
            long var8x = GenStats.threadCpuNano();
            int var10x = ChunkGenNative.fillBiomes(var5.firstCtx(), var3x, var4x, var5x);
            GenStats.BIOME_TOTAL.addAndGet(System.nanoTime() - var6x);
            GenStats.BIOME_CPU.addAndGet(GenStats.threadCpuNano() - var8x);
            GenStats.BIOME_N.incrementAndGet();
            return var10x;
         };
         Class var10 = Class.forName("com.planeta.crussty.BiomeSwap");
         var10.getMethod("apply", World.class, CrusstyChunkGenerator.CrusstyFiller.class, String[].class, int.class, int.class, long.class)
            .invoke(null, var0, var9, var18, var7, var8, var5.firstCtx());
         Logger.getLogger("CrusstyGen").info("world '" + var0.getName() + "': native biome source active (" + var18.length + " biomes)");
      } catch (Throwable var15) {
         Throwable var2 = var15;

         while (var2.getCause() != null && var2.getCause() != var2) {
            var2 = var2.getCause();
         }

         Logger.getLogger("CrusstyGen").warning("native biome source swap failed; vanilla biomes stay: " + var2);

         for (int var3 = 0; var3 < 6 && var2.getStackTrace() != null && var3 < var2.getStackTrace().length; var3++) {
            Logger.getLogger("CrusstyGen").warning("  at " + var2.getStackTrace()[var3]);
         }
      }
   }

   private static int resolveSeaLevel(WorldInfo var0) {
      return resolveSeaLevel(var0.getName());
   }

   private static int resolveSeaLevel(String var0) {
      return SEA_CACHE.computeIfAbsent(var0, var0x -> {
         try {
            World var1 = Bukkit.getWorld(var0x);
            if (var1 == null) {
               return 63;
            }

            Object var2 = var1.getClass().getMethod("getHandle").invoke(var1);
            Object var3 = var2.getClass().getMethod("getChunkSource").invoke(var2);
            Object var4 = var3.getClass().getMethod("getGenerator").invoke(var3);

            for (int var5 = 0; var5 < 4 && var4 != null; var5++) {
               String var6 = var4.getClass().getSimpleName();
               if (var6.equals("NoiseBasedChunkGenerator")) {
                  break;
               }

               try {
                  var4 = var4.getClass().getMethod("getDelegate").invoke(var4);
               } catch (NoSuchMethodException var8) {
                  break;
               }
            }

            if (var4 != null) {
               Object var10 = var4.getClass().getMethod("getSeaLevel").invoke(var4);
               int var11 = (Integer)var10;
               if (var11 >= 0 && var11 <= 320) {
                  Logger.getLogger("CrusstyGen").info("sea level resolved from NMS generator: " + var11);
                  return var11;
               }
            }
         } catch (Throwable var9) {
            Logger.getLogger("CrusstyGen").warning("sea level resolution failed, using 63: " + var9);
         }

         return 63;
      });
   }

   private static int fillMarginLight() {
      try {
         return Integer.parseInt(Objects.requireNonNullElse(System.getenv("CRUS_FILL_MARGIN_LIGHT"), "2").trim());
      } catch (Throwable var1) {
         return 2;
      }
   }

   static long fillMarginSkipped() {
      return FILL_MARGIN_SKIPPED;
   }

   // cont-208 A11 diag: honest-window direct-cache visibility (hit/live/served/cache)
   static int directServedSize() {
      int n = 0;
      for (CrusstyChunkGenerator g : DIRECT_INSTANCES.values()) {
         n += g.directServed.size();
      }
      return n;
   }

   static int directCacheSize() {
      int n = 0;
      for (CrusstyChunkGenerator g : DIRECT_INSTANCES.values()) {
         n += g.directCache.size();
      }
      return n;
   }

   private static boolean marginLight(int var0, int var1) {
      if (FILL_MARGIN_LIGHT <= 0) {
         return false;
      } else {
         int[] var2 = GenStats.windowRect();
         if (var2 == null) {
            return false;
         } else {
            int var3 = var0 < var2[0] ? var2[0] - var0 : Math.max(0, var0 - (var2[0] + var2[2]));
            int var4 = var1 < var2[1] ? var2[1] - var1 : Math.max(0, var1 - (var2[1] + var2[2]));
            return Math.max(var3, var4) >= FILL_MARGIN_LIGHT;
         }
      }
   }

   public void generateNoise(WorldInfo var1, Random var2, int var3, int var4, ChunkData var5) {
      if (marginLight(var3, var4)) {
         FILL_MARGIN_SKIPPED++;
      } else {
         long var6 = System.nanoTime();
         long var8 = var1.getSeed();
         int var10 = var1.getMinHeight();
         int var11 = var1.getMaxHeight() - var1.getMinHeight();
         CrusstyChunkGenerator.CtxPool var12 = poolFor(var1, var8, var10, var11);
         ReentrantLock[] var13 = new ReentrantLock[1];
         if (DIRECT_ENABLED) {
            DIRECT_INSTANCES.put(var1.getName(), this);
         }

         short[] var14 = this.buf.get();
         long[] var15 = MARK_BUF.get();
         int[] var16 = Arrays.copyOf(BEARD_EMPTY, BEARD_EMPTY.length);
         long var17 = 0L;
         if (!bridgeReady && !bridgeBroken) {
            initBridge(var5);
         }

         if (!NATIVE_SURFACE && !surfaceRetried && var12.hasPacks) {
            retrySurface(var12, var1);
         }

         if (DIRECT_ENABLED && !this.directFailed) {
            this.ensureDirectDriver(var1, var12);
            if (!PREWARM_ONLY) {
               this.directEnqueueNeighbors(var3, var4);
            }
         }

         CrusstyChunkGenerator.CachedFill var22 = null;
         CrusstyChunkGenerator.PackScratch packedScratch = null;
         CrusstyChunkGenerator.Prebuilt prebuilt = null;
         boolean var23 = false;
         if (DIRECT_ENABLED && !this.directFailed) {
            var22 = this.directTake(var3, var4);
            if (var22 != null && BEARD_ENABLED) {
               long var24 = System.nanoTime();
               var16 = collectBeard(var1, var3, var4, var5);
               var17 = System.nanoTime() - var24;
               var23 = true;
               if (beardHasPieces(var16)) {
                  var22 = null;
               }
            }
         }

         int var19;
         long var20;
         if (var22 != null) {
            var14 = var22.out;
            var15 = var22.marks;
            var19 = var22.nMarks;
            var20 = 0L;
            DIRECT_HITS.incrementAndGet();
            this.directMarkServed(var3, var4);
            if (var22.pb != null && PREBUILT_ON) {
               // cont-203 A9: the payload was prebuilt at prewarm — the serve
               // attaches it; the native packSections scan is skipped too.
               prebuilt = var22.pb;
            } else if (PACK_ON) {
               // cont-170: pack the cached buffer for the pack lane (the
               // fill itself is a cache hit; the pack is a pure function of
               // out[] + tables)
               CrusstyChunkGenerator.PackScratch ps = tryBuildPackTables(var5);
               if (ps != null && ChunkGenNative.packSections(
                  var14, ps.globalBits, ps.globalId, ps.matTickingB, ps.matFluidTickingB,
                  ps.matSpecialB, ps.known, ps.opaque, ps.hmapWords, ps.secMeta,
                  ps.words, ps.palIds, ps.counters, ps.tickPos, ps.tickOff
               ) == 0) {
                  packedScratch = ps;
               }
            }
         } else {
            if (DIRECT_ENABLED) {
               DIRECT_LIVE.incrementAndGet();
               this.directMarkServed(var3, var4);
            }

            if (BEARD_ENABLED && !var23) {
               long var34 = System.nanoTime();
               var16 = collectBeard(var1, var3, var4, var5);
               var17 = System.nanoTime() - var34;
            }

            long var35 = var12.acquire(var13);
            long var26 = System.nanoTime();

            try {
               CrusstyChunkGenerator.PackScratch ps = PACK_ON ? tryBuildPackTables(var5) : null;
               if (ps != null) {
                  var19 = ChunkGenNative.fillBeardPack(
                     var35, var3, var4, var14, var15, var16,
                     ps.globalBits, ps.globalId, ps.matTickingB, ps.matFluidTickingB,
                     ps.matSpecialB, ps.known, ps.opaque, ps.hmapWords, ps.secMeta,
                     ps.words, ps.palIds, ps.counters, ps.tickPos, ps.tickOff
                  );
                  if (ps.secMeta[0] >= 0) {
                     packedScratch = ps;
                  }
               } else {
                  var19 = ChunkGenNative.fillBeard(var35, var3, var4, var14, var15, var16);
               }
            } finally {
               var13[0].unlock();
            }

            var20 = System.nanoTime() - var26;
         }

         if (!bulkReady && !bulkBroken) {
            if (cachedChunkDataClass == null) {
               cachedChunkDataClass = var5.getClass();
            }

            initBulk();
         }

         long var36 = System.nanoTime();
         if (prebuilt != null) {
            layoutPrebuilt(var5, var10, var11, var14, prebuilt);
         } else if (packedScratch != null) {
            layoutPack(var5, var10, var11, var14, packedScratch);
         } else {
            layout(var5, var10, var11, var14);
         }
         long var37 = System.nanoTime() - var36;
         long var28 = System.nanoTime();
         markFluidUpdates(var5, var15, var19);
         long var30 = System.nanoTime() - var28;
         GenStats.record(System.nanoTime() - var6, var20, var37, var17, var30, var3, var4);
      }
   }

   private CrusstyChunkGenerator.CachedFill directTake(int var1, int var2) {
      Long var3 = directKey(var1, var2);
      CrusstyChunkGenerator.CachedFill var4 = this.directCache.remove(var3);
      if (var4 == null && this.directBusy.containsKey(var3)) {
         for (int var5 = 0; var5 < 60 && this.directBusy.containsKey(var3); var5++) {
            LockSupport.parkNanos(300000L);
            var4 = this.directCache.remove(var3);
            if (var4 != null) {
               break;
            }
         }
      }

      return var4;
   }

   private void directEnqueueNeighbors(int var1, int var2) {
      int var3 = DIRECT_RING;
      if (this.directQueued.get() < 256) {
         for (int var4 = -var3; var4 <= var3; var4++) {
            for (int var5 = -var3; var5 <= var3; var5++) {
               if (var4 != 0 || var5 != 0) {
                  int var6 = var1 + var4;
                  int var7 = var2 + var5;
                  Long var8 = directKey(var6, var7);
                  if (!this.directServed.containsKey(var8) && !this.directCache.containsKey(var8) && !this.directBusy.containsKey(var8)) {
                     if (this.directQueued.get() >= DIRECT_QUEUE_CAP) {
                        return;
                     }

                     if (this.directCache.size() >= DIRECT_MAX) {
                        this.directEvictFifo();
                     }

                     this.directQueued.incrementAndGet();
                     this.directQueue.offer(new long[]{var6, var7});
                  }
               }
            }
         }
      }
   }

   private void ensureDirectDriver(WorldInfo var1, CrusstyChunkGenerator.CtxPool var2) {
      if (this.directThread == null || !this.directThread.isAlive()) {
         if (!var2.hasPacks || surfaceRetried || NATIVE_SURFACE) {
            synchronized (this) {
               if (this.directThread == null || !this.directThread.isAlive()) {
                  String var4 = var1.getName();
                  int var5 = Math.max(1, directEnv("CRUS_DIRECT_THREADS", 2));
                  Thread var6 = null;

                  for (int var7 = 0; var7 < var5; var7++) {
                     Thread var8 = new Thread(() -> this.directDrive(var1, var2, var4), "crussty-direct-" + var4 + "-" + var7);
                     var8.setDaemon(true);
                     var8.setPriority(5);
                     if (var6 == null) {
                        var6 = var8;
                     }

                     var8.start();
                  }

                  this.directThread = var6;
                  this.directWorldInfo = var1;
                  this.directPool = var2;
                  LOG.info("direct-prefetch drivers started (threads=" + var5 + " ring=" + DIRECT_RING + " max=" + DIRECT_MAX + " queue=256)");
               }
            }
         }
      }
   }

   // $VF: Could not verify finally blocks. A semaphore variable has been added to preserve control flow.
   // Please report this to the Vineflower issue tracker, at https://github.com/Vineflower/vineflower/issues with a copy of the class file (if you have the rights to distribute it!)
   private void directDrive(WorldInfo var1, CrusstyChunkGenerator.CtxPool var2, String var3) {
      int var4 = 0;
      long var5 = System.nanoTime();
      long[] var7 = new long[65536];
      ReentrantLock[] var8 = new ReentrantLock[1];
      int var9 = Math.max(1, DIRECT_BATCH);
      int[] var10 = new int[var9 * 2];
      short[] var11 = new short[var9 * 98304];
      long[] var12 = new long[var9 * 65536];
      int[] var13 = new int[var9];

      label371:
      while (true) {
         // cont-198: the driver pauses while the measured window is armed —
         // the prewarm covered rect+ring1 BEFORE the arm; in-window driver
         // fills steal fill-ctx + CPU from the demand path (measured DM-leg:
         // 398 live driver fills inside the volley = the TERRAIN wave
         // inflated 3x, 204 window serves missed the racing cache). The
         // window rect clears only on the next stats reset (the leg ends).
         if (GenStats.windowRect() != null) {
            LockSupport.parkNanos(100000000L);
            continue;
         }
         int var14 = 0;

         while (var14 < var9) {
            long[] var15 = this.directQueue.poll();
            if (var15 == null) {
               break;
            }

            this.directQueued.decrementAndGet();
            int var16 = (int)var15[0];
            int var17 = (int)var15[1];
            Long var18 = directKey(var16, var17);
            if (!this.directServed.containsKey(var18) && !this.directCache.containsKey(var18) && this.directBusy.putIfAbsent(var18, Boolean.TRUE) == null) {
               var10[var14 * 2] = var16;
               var10[var14 * 2 + 1] = var17;
               var14++;
            }
         }

         if (var14 == 0) {
            if (System.nanoTime() - var5 > 10000000000L) {
               var5 = System.nanoTime();
               LOG.info(
                  "direct-prefetch: hits="
                     + DIRECT_HITS.get()
                     + " live="
                     + DIRECT_LIVE.get()
                     + " batchfills="
                     + DIRECT_BATCH_FILLS.get()
                     + " cache="
                     + this.directCache.size()
               );
            }

            LockSupport.parkNanos(20000000L);
         } else {
            while (true) {
               boolean var35 = false /* VF: Semaphore variable */;

               label377: {
                  label378: {
                     label379: {
                        try {
                           var35 = true;
                           if (var14 > 0 && this.directCache.size() >= DIRECT_MAX) {
                              this.directBusy.remove(directKey(var10[(var14 - 1) * 2], var10[(var14 - 1) * 2 + 1]));
                              var14--;
                              continue;
                           }

                           if (var14 == 0) {
                              var35 = false;
                              break label379;
                           }

                           int var45 = 0;
                           long var50 = var2.acquire(var8);

                           try {
                              int[] var51 = var14 == var9 ? var10 : Arrays.copyOfRange(var10, 0, var14 * 2);
                              var45 = ChunkGenNative.fillBatch(var50, var51, var11, var12, var13, 2);
                           } finally {
                              var8[0].unlock();
                           }

                           int var52 = 0;
                           int var19 = var45 > 0 ? var45 : var14;
                           DIRECT_BATCH_FILLS.addAndGet(var19);

                           for (int var20 = 0; var20 < var19; var20++) {
                              int var21 = var10[var20 * 2];
                              int var22 = var10[var20 * 2 + 1];
                              int var23 = var13[var20];
                              short[] var24 = Arrays.copyOfRange(var11, var20 * 98304, (var20 + 1) * 98304);
                              long[] var25 = Arrays.copyOfRange(var12, var52, var52 + var23);
                              var52 += var23;
                              Long var26 = directKey(var21, var22);
                              if (!this.directServed.containsKey(var26)) {
                                 CrusstyChunkGenerator.CachedFill cf = new CrusstyChunkGenerator.CachedFill(var24, var25, var23);
                                 // cont-203 A9: prebuild the section payload off-window
                                 cf.pb = tryPrebuild(var24);
                                 this.directCache.put(var26, cf);
                                 synchronized (this.directOrderLock) {
                                    this.directOrder.addLast(var26);
                                 }
                              }
                           }

                           for (int var53 = var19; var53 < var14; var53++) {
                              this.directBusy.remove(directKey(var10[var53 * 2], var10[var53 * 2 + 1]));
                           }

                           var4 = 0;
                           var35 = false;
                        } catch (Throwable var42) {
                           if (++var4 >= 3) {
                              LOG.warning("direct-prefetch driver parked after failures: " + var42);
                              this.directFailed = true;
                              var35 = false;
                              break label377;
                           }

                           var35 = false;
                           break label378;
                        } finally {
                           if (var35) {
                              for (int var30 = 0; var30 < var14; var30++) {
                                 this.directBusy.remove(directKey(var10[var30 * 2], var10[var30 * 2 + 1]));
                              }
                           }
                        }

                        int var47 = 0;

                        while (true) {
                           if (var47 >= var14) {
                              continue label371;
                           }

                           this.directBusy.remove(directKey(var10[var47 * 2], var10[var47 * 2 + 1]));
                           var47++;
                        }
                     }

                     int var48 = 0;

                     while (true) {
                        if (var48 >= var14) {
                           continue label371;
                        }

                        this.directBusy.remove(directKey(var10[var48 * 2], var10[var48 * 2 + 1]));
                        var48++;
                     }
                  }

                  int var44 = 0;

                  while (true) {
                     if (var44 >= var14) {
                        continue label371;
                     }

                     this.directBusy.remove(directKey(var10[var44 * 2], var10[var44 * 2 + 1]));
                     var44++;
                  }
               }

               for (int var49 = 0; var49 < var14; var49++) {
                  this.directBusy.remove(directKey(var10[var49 * 2], var10[var49 * 2 + 1]));
               }

               return;
            }
         }
      }
   }

   private static void layout(ChunkData var0, int var1, int var2, short[] var3) {
      if (bulkReady) {
         layoutBulk(var0, var1, var2, var3, GenStats.MATERIALS);
      } else {
         layoutV1(var0, var1, var2, var3, GenStats.MATERIALS);
      }
   }

   private static void layoutV1(ChunkData var0, int var1, int var2, short[] var3, Material[] var4) {
      int var5 = 0;

      for (int var6 = 0; var6 < var2; var6++) {
         for (int var7 = 0; var7 < 16; var7++) {
            for (int var8 = 0; var8 < 16; var8++) {
               short var9 = var3[var5++];
               if (var9 != 0) {
                  Material var10 = var9 < var4.length ? var4[var9] : null;
                  if (var10 != null) {
                     var0.setBlock(var8, var6 + var1, var7, var10);
                  }
               }
            }
         }
      }
   }

   private static Unsafe locateUnsafe() {
      try {
         Field var0 = Unsafe.class.getDeclaredField("theUnsafe");
         var0.setAccessible(true);
         return (Unsafe)var0.get(null);
      } catch (Throwable var1) {
         return null;
      }
   }

   private static Object unsafeGetObj(long var0, Object var2) {
      return UNSAFE.getObject(var2, var0);
   }

   private static MethodHandle repairGetter(Field var0) {
      try {
         var0.setAccessible(true);
         return MethodHandles.lookup().unreflectGetter(var0);
      } catch (Throwable var6) {
         try {
            return MethodHandles.privateLookupIn(var0.getDeclaringClass(), MethodHandles.lookup()).unreflectGetter(var0);
         } catch (Throwable var5) {
            if (UNSAFE != null && !Modifier.isStatic(var0.getModifiers())) {
               try {
                  long var1 = UNSAFE.objectFieldOffset(var0);
                  MethodHandle var3 = MethodHandles.lookup()
                     .findStatic(CrusstyChunkGenerator.class, "unsafeGetObj", MethodType.methodType(Object.class, long.class, Object.class));
                  return MethodHandles.insertArguments(var3, 0, var1);
               } catch (Throwable var4) {
               }
            }

            return null;
         }
      }
   }

   private static boolean initBulk() {
      synchronized (BULK_LOCK) {
         if (!bulkReady && !bulkBroken) {
            try {
               Class var1 = Class.forName("org.bukkit.craftbukkit.generator.CraftChunkData");
               mGetHandle = var1.getMethod("getHandle");
               Class var2 = Class.forName("net.minecraft.world.level.chunk.ChunkAccess");
               mGetSectionsAcc = var2.getMethod("getSections");
               Class var3 = Class.forName("net.minecraft.world.level.chunk.LevelChunkSection");
               Field var4 = var3.getDeclaredField("states");
               var4.setAccessible(true);
               Class var5 = var4.getType();
               mFillState = var5.getMethod("getAndSetUnchecked", int.class, int.class, int.class, Object.class);
               Object var6 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);
               bulkRegistryObj = var6;

               Class var7;
               try {
                  var7 = Class.forName("net.minecraft.world.level.chunk.Strategy");
               } catch (ClassNotFoundException var53) {
                  var7 = Class.forName("net.minecraft.world.level.chunk.PalettedContainer$Strategy");
               }

               Object var8;
               try {
                  var8 = var7.getMethod("createForBlockStates", Class.forName("net.minecraft.core.IdMap")).invoke(null, var6);
               } catch (Throwable var52) {
                  var8 = var7.getField("SECTION_STATES").get(null);
               }

               try {
                  ctorPal = var5.getConstructor(Object.class, var7, Object[].class);
                  ctorPalPreset = true;
               } catch (NoSuchMethodException var51) {
                  ctorPal = var5.getConstructor(var6.getClass(), Object.class, var7);
                  ctorPalPreset = false;
               }

               sectionStrategyField = var8;
               mGetAndSetUnch = var5.getMethod("getAndSetUnchecked", int.class, int.class, int.class, Object.class);
               fNonEmpty = var3.getDeclaredField("nonEmptyBlockCount");
               fTickingBlock = var3.getDeclaredField("tickingBlockCount");
               fTickingFluid = var3.getDeclaredField("tickingFluidCount");
               fSpecial = var3.getDeclaredField("specialCollidingBlocks");
               fTickingList = var3.getDeclaredField("tickingBlocks");
               fTickingList.setAccessible(true);

               try {
                  mTickingAdd = fTickingList.getType().getMethod("add", short.class);
               } catch (Throwable var50) {
                  mTickingAdd = null;
               }

               try {
                  mTickingListClear = fTickingList.getType().getMethod("clear");
               } catch (Throwable var49) {
                  mTickingListClear = null;
               }

               fNonEmpty.setAccessible(true);
               fTickingBlock.setAccessible(true);
               fTickingFluid.setAccessible(true);
               fSpecial.setAccessible(true);
               fTickingList.setAccessible(true);
               mhNonEmptySet = unreflectSet(fNonEmpty);
               mhTickingBlockSet = unreflectSet(fTickingBlock);
               mhTickingFluidSet = unreflectSet(fTickingFluid);
               mhSpecialSet = unreflectSet(fSpecial);
               mhTickingListGet = unreflectGet(fTickingList);
               try {
                  mhTickingListSet = unreflectSet(fTickingList);
               } catch (Throwable var49b) {
                  mhTickingListSet = null;
               }
               try {
                  tickListCtor = fTickingList.getType().getDeclaredConstructor();
                  tickListCtor.setAccessible(true);
               } catch (Throwable var49c) {
                  tickListCtor = null;
               }
               Class var9 = Class.forName("ca.spottedleaf.moonrise.patches.collisions.CollisionUtil");
               Class var10 = Class.forName("net.minecraft.world.level.block.state.BlockBehaviour$BlockStateBase");
               mSpecialPred = var9.getMethod("isSpecialCollidingBlock", var10);
               Class var11 = Class.forName("net.minecraft.world.level.levelgen.Heightmap");
               fIsOpaque = var11.getDeclaredField("isOpaque");
               fIsOpaque.setAccessible(true);
               mhIsOpaqueGet = unreflectGet(fIsOpaque);
               mSetRawData = var11.getMethod(
                  "setRawData",
                  Class.forName("net.minecraft.world.level.chunk.ChunkAccess"),
                  Class.forName("net.minecraft.world.level.levelgen.Heightmap$Types"),
                  long[].class
               );
               mGetRawData = var11.getMethod("getRawData");
               fChunkHeightmaps = var2.getField("heightmaps");
               mhChunkHmapsGet = unreflectGet(fChunkHeightmaps);
               Class var12 = Class.forName("net.minecraft.world.level.block.Block");
               mDefaultBlockState = var12.getMethod("defaultBlockState");

               Class var13;
               try {
                  var13 = Class.forName("org.bukkit.craftbukkit.util.CraftBlockType");
               } catch (ClassNotFoundException var48) {
                  var13 = Class.forName("org.bukkit.craftbukkit.block.CraftBlockType");
               }

               Method var14 = var13.getMethod("bukkitToMinecraft", Material.class);
               Material[] var15 = GenStats.MATERIALS;
               Object[] var16 = new Object[var15.length];
               int var17 = 0;

               for (int var18 = 0; var18 < var15.length; var18++) {
                  if (var15[var18] != null) {
                     try {
                        Object var19 = var14.invoke(null, var15[var18]);
                        var16[var18] = mDefaultBlockState.invoke(var19);
                        var17++;
                     } catch (Throwable var47) {
                        var16[var18] = null;
                     }
                  }
               }

               if (var17 < 4) {
                  throw new IllegalStateException("material mapping failed");
               }

               sectionStatesById = var16;
               bulkFieldStates = var4;
               mhBulkStatesGet = unreflectGet(var4);
               if (TEST_BREAK_UNREFLECT) {
                  mhBulkStatesGet = null;
                  LOG.warning("[reflect] TEST hook: mhBulkStatesGet forced to null (CRUS_TEST_BREAK_UNREFLECT=1) — self-heal will engage");
               }

               fPalData = var5.getField("data");
               mhPalDataSet = unreflectSet(fPalData);
               Class var57 = Class.forName("net.minecraft.world.level.chunk.PalettedContainer$Data");

               Class var58;
               try {
                  var58 = Class.forName("net.minecraft.world.level.chunk.Configuration");
               } catch (ClassNotFoundException var46) {
                  var58 = Class.forName("net.minecraft.world.level.chunk.PalettedContainer$Configuration");
               }

               ctorData = var57.getConstructor(var58, Class.forName("net.minecraft.util.BitStorage"), Class.forName("net.minecraft.world.level.chunk.Palette"));
               Class var20 = Class.forName("net.minecraft.world.level.block.Blocks");
               Object var21 = var20.getField("AIR").get(null);
               Object var22 = mDefaultBlockState.invoke(var21);
               Object var23 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);
               Object var24 = ctorPalPreset ? ctorPal.newInstance(var22, sectionStrategyField, null) : ctorPal.newInstance(var23, var22, sectionStrategyField);
               airState = var22;
               Object var25 = fPalData.get(var24);
               Method var26 = var25.getClass().getMethod("configuration");
               cfgSingleton = var26.invoke(var25);
               Method var27 = cfgSingleton.getClass().getMethod("factory");
               var27.setAccessible(true);
               var26.setAccessible(true);
               Method var28 = cfgSingleton.getClass().getMethod("bits");
               var28.setAccessible(true);
               singletonBits = (Integer)var28.invoke(cfgSingleton);

               try {
                  mPalCreate = Class.forName("net.minecraft.world.level.chunk.Palette$Factory").getMethod("create", int.class, List.class);
                  mPalCreate263 = true;
               } catch (NoSuchMethodException var45) {
                  mPalCreate = Class.forName("net.minecraft.world.level.chunk.Palette$Factory")
                     .getMethod(
                        "create",
                        int.class,
                        Class.forName("net.minecraft.core.IdMap"),
                        Class.forName("net.minecraft.world.level.chunk.PaletteResize"),
                        List.class
                     );
                  mPalCreate263 = false;
               }

               factorySingleton = var27.invoke(cfgSingleton);
               Object var29 = var16[1] != null ? var16[1] : var16[2];
               mGetAndSetUnch.invoke(var24, 0, 0, 0, var29);
               Object var30 = fPalData.get(var24);
               cfgLinear = var26.invoke(var30);
               factoryLinear = var27.invoke(cfgLinear);
               linearBits = (Integer)var28.invoke(cfgLinear);
               Object var31 = null;

               try {
                  Method var32 = var23.getClass().getMethod("byId", int.class);

                  for (int var33 = 0; var33 < 17; var33++) {
                     Object var34 = var33 == 0 ? var22 : var32.invoke(var23, var33);
                     if (var34 != null) {
                        mGetAndSetUnch.invoke(var24, var33 & 15, var33 >> 4 & 15, 0, var34);
                     }
                  }

                  var31 = fPalData.get(var24);
               } catch (Throwable var54) {
                  var31 = null;
               }

               if (var31 != null) {
                  cfgGlobal = var26.invoke(var31);
                  Method var60 = cfgGlobal.getClass().getMethod("bits");
                  var60.setAccessible(true);
                  globalBits = (Integer)var60.invoke(cfgGlobal);
                  Method var62 = var31.getClass().getMethod("palette");
                  var62.setAccessible(true);
                  globalPaletteObj = var62.invoke(var31);
                  Method var64 = var23.getClass().getMethod("getId", Object.class);
                  airGlobalId = (Integer)var64.invoke(var23, var22);
               } else {
                  cfgGlobal = null;
                  globalPaletteObj = null;
                  globalBits = 0;
                  airGlobalId = 0;
               }

               ctorSimpleBit = Class.forName("net.minecraft.util.SimpleBitStorage").getConstructor(int.class, int.class, long[].class);
               ctorZeroBit = Class.forName("net.minecraft.util.ZeroBitStorage").getConstructor(int.class);
               palIdxScratch = new int[var16.length];
               int var61 = var15.length;
               matAir = new boolean[var61];
               matTicking = new boolean[var61];
               matFluidTicking = new boolean[var61];
               matSpecial = new boolean[var61];
               globalIdById = new int[var61];
               Class var63 = Class.forName("net.minecraft.world.level.block.state.BlockState");
               Method var65 = var63.getMethod("isAir");
               Method var35 = var63.getMethod("isRandomlyTicking");
               Method var36 = var63.getMethod("getFluidState");
               Class var37 = Class.forName("net.minecraft.world.level.material.FluidState");
               Method var38 = var37.getMethod("isRandomlyTicking");
               Method var39 = var37.getMethod("isEmpty");

               for (int var40 = 0; var40 < var61; var40++) {
                  Object var41 = var16[var40];
                  if (var41 == null) {
                     matAir[var40] = true;
                  } else {
                     matAir[var40] = (Boolean)var65.invoke(var41);
                     matTicking[var40] = (Boolean)var35.invoke(var41);
                     Object var42 = var36.invoke(var41);
                     matFluidTicking[var40] = (Boolean)var38.invoke(var42) && !(Boolean)var39.invoke(var42);
                     matSpecial[var40] = (Boolean)mSpecialPred.invoke(null, var41);
                  }
               }

               if (cfgGlobal != null) {
                  Method var66 = Class.forName("net.minecraft.world.level.block.Block")
                     .getField("BLOCK_STATE_REGISTRY")
                     .get(null)
                     .getClass()
                     .getMethod("getId", Object.class);
                  Object var67 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);

                  for (int var68 = 0; var68 < var61; var68++) {
                     Object var43 = var16[var68];
                     globalIdById[var68] = var43 == null ? airGlobalId : (Integer)var66.invoke(var67, var43);
                  }
               }

               bulkReady = true;
               bulkFailReason = null;
               carveSwapOk = bulkReady
                  && fPalData != null
                  && mhPalDataSet != null
                  && ctorData != null
                  && cfgSingleton != null
                  && factorySingleton != null
                  && mPalCreate != null
                  && ctorZeroBit != null
                  && mhNonEmptySet != null
                  && mhTickingBlockSet != null
                  && mhTickingFluidSet != null
                  && mhSpecialSet != null
                  && mhTickingListGet != null
                  && mTickingAdd != null
                  && mTickingListClear != null
                  && mhBulkStatesGet != null
                  && bulkFieldStates != null
                  && sectionStatesById != null
                  && matTicking != null
                  && matFluidTicking != null
                  && matSpecial != null;
               if (!carveSwapOk) {
                  LOG.warning("carve uniform-swap machinery incomplete — carver apply keeps the per-op path");
               }
            } catch (Throwable var55) {
               bulkBroken = true;
               bulkFailReason = var55.getClass().getSimpleName() + ": " + var55.getMessage() + (var55.getCause() != null ? " / cause " + var55.getCause() : "");
               LOG.warning("bulk section layout unavailable, using per-block path: " + var55);
            }

            return bulkReady;
         } else {
            return bulkReady;
         }
      }
   }

   static boolean carveSwapReady() {
      return carveSwapOk && !carveSwapBroken && "1".equals(System.getenv("CRUS_CARVER_FOLD"));
   }

   static boolean carveSwapUniform(Object var0, short var1) {
      try {
         Object var2 = var1 != 0 ? sectionStatesById[var1] : airState;
         if (var2 != null && !bulkBroken) {
            Object var3 = hGet(mhBulkStatesGet, bulkFieldStates, var0);
            if (var3 == null) {
               return false;
            } else {
               Object var4 = mPalCreate263
                  ? mPalCreate.invoke(factorySingleton, singletonBits, List.of(var2))
                  : mPalCreate.invoke(factorySingleton, singletonBits, bulkRegistryObj, var3, List.of(var2));
               Object var5 = ctorZeroBit.newInstance(4096);
               Object var6 = ctorData.newInstance(cfgSingleton, var5, var4);
               hSet(mhPalDataSet, fPalData, var3, var6);
               short var7 = (short)(var1 != 0 ? 4096 : 0);
               short var8 = (short)(var1 != 0 && matTicking[var1] ? 4096 : 0);
               short var9 = (short)(var1 != 0 && matFluidTicking[var1] ? 4096 : 0);
               short var10 = (short)(var1 != 0 && matSpecial[var1] ? 4096 : 0);
               hSetShort(mhNonEmptySet, fNonEmpty, var0, var7);
               hSetShort(mhTickingBlockSet, fTickingBlock, var0, var8);
               hSetShort(mhTickingFluidSet, fTickingFluid, var0, var9);
               hSetShort(mhSpecialSet, fSpecial, var0, var10);
               Object var11 = hGet(mhTickingListGet, fTickingList, var0);
               if (mTickingListClear != null) {
                  mTickingListClear.invoke(var11);
               }

               if (var8 > 0) {
                  for (int var12 = 0; var12 < 4096; var12++) {
                     mTickingAdd.invoke(var11, (short)var12);
                  }
               }

               return true;
            }
         } else {
            return false;
         }
      } catch (Throwable var13) {
         if (!carveSwapBroken) {
            carveSwapBroken = true;
            LOG.warning("carve uniform swap failed once — lane disabled: " + var13);
         }

         return false;
      }
   }

   private static Class<?> chunkDataClass() {
      Class var0 = cachedChunkDataClass;
      if (var0 == null) {
         throw new IllegalStateException("no runtime chunk-data class yet");
      } else {
         return var0;
      }
   }

   private static void layoutBulk(ChunkData var0, int var1, int var2, short[] var3, Material[] var4) {
      long var5 = System.nanoTime();
      Object[] var7 = new Object[valuesScratch.length];
      // cont-170: var8 is allocated below from the ssbSnap snapshot (race fix)


      try {
         Object var9 = mGetHandle.invoke(var0);
         Object[] var10 = (Object[])mGetSectionsAcc.invoke(var9);
         if (var10 == null || var10.length == 0) {
            GenStats.BULK_BROKEN_COUNT.incrementAndGet();
            layoutV1(var0, var1, var2, var3, var4);
            return;
         }

         Object var11 = bulkRegistryObj;
         if (var11 == null) {
            GenStats.BULK_BROKEN_COUNT.incrementAndGet();
            layoutV1(var0, var1, var2, var3, var4);
            return;
         }

         GenStats.LAY_SETUP_TOTAL.addAndGet(System.nanoTime() - var5);
         long var12 = System.nanoTime();
         // cont-170: snapshot pairing — var8 is sized by the table length
         // captured HERE; extendPalette may replace sectionStatesById with a
         // LONGER array mid-call (lazy deco state registration), and the old
         // code then indexed var8 with ids valid only against the new table
         // -> AIOOBE -> permanent bulkBroken -> layoutV1 for the rest of the
         // run. All layoutBulk reads now go through the same snapshot.
         Object[] ssbSnap = sectionStatesById;
         int[] var8 = new int[ssbSnap != null ? ssbSnap.length : 1];
         // cont-170 ROOT-CAUSE FIX: this was `short var14` — 8 sections x
         // 4096 = 32768 overflows Short.MAX_VALUE, the offset goes negative
         // (-32768) and layoutBulk throws AIOOBE on EVERY chunk (section 8),
         // the catch repairs via layoutV1 and bulkBroken goes permanent.
         // The bulk path has NEVER processed more than 8 sections since
         // birth (LAY_PATH glob=8.0 in every stats line was the signature).
         int var14 = 0;

         for (int var15 = 0; var15 < var10.length; var15++) {
            Object var16 = var10[var15];
            short var17 = var3[var14];
            boolean var18 = var17 != 0;
            int var19 = var14;

            for (int var20 = 1; var20 < 4096; var20++) {
               if (var3[var19 + var20] != 0) {
                  var18 = true;
                  break;
               }
            }

            var14 += 4096;
            if (!var18) {
               GenStats.BULK_AIR.incrementAndGet();
            } else if (var16 != null) {
               Object var51 = hGet(mhBulkStatesGet, bulkFieldStates, var16);
               boolean var52 = false;
               int var53 = 0;
               int var54 = 0;
               int var55 = 0;
               int var57 = 0;
               long var26 = System.nanoTime();
               byte var28 = 0;

               try {
                  if (swapFail == null && !swapProbed) {
                     swapProbed = true;
                  }

                  Object var29 = bulkRegistryObj;
                  int var59 = 1;
                  int[] var31 = new int[16];
                  int var32 = 0;
                  boolean var33 = false;

                  for (int var34 = 0; var34 < 4096 && !var33; var34++) {
                     short var35 = var3[var19 + var34];
                     if (var35 != 0 && ssbSnap[var35] != null && var8[var35] == 0) {
                        if (var59 >= 16) {
                           var33 = true;
                           break;
                        }

                        var7[var59] = ssbSnap[var35];
                        var8[var35] = var59;
                        var31[var32++] = var35;
                        var59++;
                     }
                  }

                  if (var33) {
                     if (cfgGlobal != null) {
                        try {
                           int var65 = globalBits;
                           int var70 = 64 / var65;
                           long[] var36 = new long[(4096 + var70 - 1) / var70];
                           long var37 = var65 >= 64 ? -1L : (1L << var65) - 1L;

                           for (int var39 = 0; var39 < 4096; var39++) {
                              short var40 = var3[var19 + var39];
                              int var41;
                              if (var40 != 0 && ssbSnap[var40] != null) {
                                 var41 = globalIdById[var40];
                                 var53++;
                                 if (matTicking[var40]) {
                                    var54++;
                                 }

                                 if (matFluidTicking[var40]) {
                                    var55++;
                                 }

                                 if (matSpecial[var40]) {
                                    var57++;
                                 }
                              } else {
                                 var41 = airGlobalId;
                              }

                              var36[var39 / var70] = var36[var39 / var70] | (var41 & var37) << var39 % var70 * var65;
                           }

                           Object var81 = ctorSimpleBit.newInstance(var65, 4096, var36);
                           Object var84 = ctorData.newInstance(cfgGlobal, var81, globalPaletteObj);
                           hSet(mhPalDataSet, fPalData, var51, var84);
                           var52 = true;
                           var28 = 3;
                        } catch (Throwable var44) {
                           var52 = false;
                        }
                     }

                     for (int var66 = 0; var66 < var32; var66++) {
                        var8[var31[var66]] = 0;
                     }
                  } else {
                     Object var67 = null;
                     Object var71 = null;
                     Object var74 = null;
                     if (var59 == 1) {
                        Object var76 = var3[var19] != 0 ? ssbSnap[var3[var19] & 0xFFFF] : airState;
                        if (var76 != null) {
                           var74 = cfgSingleton;
                           var71 = mPalCreate263
                              ? mPalCreate.invoke(factorySingleton, singletonBits, List.of(var76))
                              : mPalCreate.invoke(factorySingleton, singletonBits, var29, var51, List.of(var76));
                           var67 = ctorZeroBit.newInstance(4096);
                           var52 = true;
                           var28 = 1;
                           short var80 = var3[var19];
                           var53 = 4096;
                           if (var80 != 0) {
                              if (matTicking[var80]) {
                                 var54 = 4096;
                              }

                              if (matFluidTicking[var80]) {
                                 var55 = 4096;
                              }

                              if (matSpecial[var80]) {
                                 var57 = 4096;
                              }
                           }
                        } else {
                           for (int var79 = 0; var79 < var32; var79++) {
                              var8[var31[var79]] = 0;
                           }

                           var52 = false;
                        }
                     } else {
                        var74 = cfgLinear;
                        ArrayList var75 = new ArrayList(var59);
                        var75.add(airState);

                        for (int var38 = 1; var38 < var59; var38++) {
                           var75.add(var7[var38]);
                        }

                        var71 = mPalCreate263
                           ? mPalCreate.invoke(factoryLinear, linearBits, var75)
                           : mPalCreate.invoke(factoryLinear, linearBits, var29, var51, var75);
                        long[] var78 = new long[256];

                        for (int var82 = 0; var82 < 4096; var82++) {
                           short var85 = var3[var19 + var82];
                           int var86 = var85 != 0 && sectionStatesById[var85] != null ? var8[var85] : 0;
                           if (var86 != 0) {
                              int var42 = var82 >> 4;
                              int var43 = (var82 & 15) << 2;
                              var78[var42] |= (long)var86 << var43;
                              var53++;
                              if (matTicking[var85]) {
                                 var54++;
                              }

                              if (matFluidTicking[var85]) {
                                 var55++;
                              }

                              if (matSpecial[var85]) {
                                 var57++;
                              }
                           }
                        }

                        var67 = ctorSimpleBit.newInstance(4, 4096, var78);
                        var52 = true;
                        var28 = 2;

                        for (int var83 = 0; var83 < var32; var83++) {
                           var8[var31[var83]] = 0;
                        }
                     }

                     if (var52) {
                        Object var77 = ctorData.newInstance(var74, var67, var71);
                        hSet(mhPalDataSet, fPalData, var51, var77);
                     }
                  }
               } catch (Throwable var45) {
                  var52 = false;
                  if (swapFail == null) {
                     StackTraceElement var30 = var45.getStackTrace().length > 0 ? var45.getStackTrace()[0] : null;
                     swapFail = var45.getClass().getSimpleName()
                        + (var45.getMessage() != null ? ": " + var45.getMessage() : "")
                        + " @ "
                        + (var30 != null ? var30.toString() : "?");
                  }
               }

               GenStats.LAY_PATH_NS[var28].addAndGet(System.nanoTime() - var26);
               if (!var52) {
                  var28 = 4;
               }

               GenStats.LAY_PATH_COUNT[var28].incrementAndGet();
               int var58;
               int var60;
               int var61;
               int var62;
               if (var52) {
                  var58 = var53;
                  var60 = var54;
                  var61 = var55;
                  var62 = var57;
               } else {
                  var58 = 0;
                  var60 = 0;
                  var61 = 0;
                  var62 = 0;

                  for (int var63 = 0; var63 < 4096; var63++) {
                     short var68 = var3[var19 + var63];
                     if (var68 != 0) {
                        Object var72 = var68 > 0 && (var68 & 0xFFFF) < ssbSnap.length ? ssbSnap[var68 & 0xFFFF] : null;
                        if (var72 != null) {
                           mGetAndSetUnch.invoke(var51, var63 & 15, var63 >> 8, var63 >> 4 & 15, var72);
                           var58++;
                           if (var68 < matTicking.length && matTicking[var68]) {
                              var60++;
                           }

                           if (var68 < matFluidTicking.length && matFluidTicking[var68]) {
                              var61++;
                           }

                           if (var68 < matSpecial.length && matSpecial[var68]) {
                              var62++;
                           }
                        }
                     }
                  }
               }

               hSetShort(mhNonEmptySet, fNonEmpty, var16, (short)var58);
               hSetShort(mhTickingBlockSet, fTickingBlock, var16, (short)var60);
               hSetShort(mhTickingFluidSet, fTickingFluid, var16, (short)var61);
               hSetShort(mhSpecialSet, fSpecial, var16, (short)var62);
               if (var60 > 0) {
                  Object var64 = hGet(mhTickingListGet, fTickingList, var16);

                  for (int var69 = 0; var69 < 4096; var69++) {
                     short var73 = var3[var19 + var69];
                     if (var73 != 0 && matTicking[var73]) {
                        mTickingAdd.invoke(var64, (short)var69);
                     }
                  }
               }

               if (var28 == 1) {
                  GenStats.BULK_FILLED.incrementAndGet();
               } else if (var28 == 4) {
                  if (uniform2(var3, var19)) {
                     GenStats.BULK_FILLED.incrementAndGet();
                  } else {
                     GenStats.BULK_MIXED.incrementAndGet();
                  }
               } else {
                  GenStats.BULK_MIXED.incrementAndGet();
               }
            } else {
               int var50 = var15 * 16;

               for (int var21 = 0; var21 < 16; var21++) {
                  for (int var22 = 0; var22 < 16; var22++) {
                     for (int var23 = 0; var23 < 16; var23++) {
                        short var24 = var3[var19 + (var21 << 8) + (var22 << 4) + var23];
                        if (var24 != 0) {
                           if (var24 < var4.length) {
                              Material var25 = var4[var24];
                              if (var25 != null) {
                                 var0.setBlock(var23, var50 + var21 + var1, var22, var25);
                              }
                           } else {
                              BlockData var56 = bdataById != null && var24 < bdataById.length ? bdataById[var24] : null;
                              if (var56 != null) {
                                 var0.setRegion(var23, var50 + var21 + var1, var22, var23, var50 + var21 + var1, var22, var56);
                              }
                           }
                        }
                     }
                  }
               }
            }
         }

         GenStats.LAY_SEC_TOTAL.addAndGet(System.nanoTime() - var12);
         long var47 = System.nanoTime();
         rebuildHeightmaps(var9, var3, var1);
         GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - var47);
         String var48 = null;
         if (shouldSelfVerify()) {
            long var49 = System.nanoTime();
            var48 = verifyChunk(var0, var1, var2, var3);
            GenStats.LAY_VER_TOTAL.addAndGet(System.nanoTime() - var49);
         }

         if (var48 != null) {
            bulkBroken = true;
            bulkFailReason = "verify " + var48;
            LOG.warning("bulk layout self-check failed, repairing chunk via v1: " + var48);
            layoutFull(var0, var1, var2, var3, var4);
            return;
         }
      } catch (Throwable var46) {
         bulkBroken = true;
         bulkFailReason = "runtime " + var46.getClass().getSimpleName() + ": " + var46.getMessage();
         LOG.warning("bulk layout failed once, disabling: " + var46);
         LOG.log(java.util.logging.Level.WARNING, "bulk layout AIOOBE stack:", var46);
         layoutV1(var0, var1, var2, var3, var4);
      }
   }

   private static boolean uniform2(short[] var0, int var1) {
      short var2 = var0[var1];

      for (int var3 = 1; var3 < 4096; var3++) {
         if (var0[var1 + var3] != var2) {
            return false;
         }
      }

      return true;
   }

   private static MethodHandle unreflectGet(Field var0) {
      try {
         var0.setAccessible(true);
         return MethodHandles.lookup().unreflectGetter(var0);
      } catch (Throwable var4) {
         try {
            return MethodHandles.privateLookupIn(var0.getDeclaringClass(), MethodHandles.lookup()).unreflectGetter(var0);
         } catch (Throwable var3) {
            LOG.warning(
               "[reflect] getter handle unavailable for "
                  + var0.getDeclaringClass().getSimpleName()
                  + "."
                  + var0.getName()
                  + " — bare="
                  + var4.getClass().getSimpleName()
                  + " deep="
                  + var3.getClass().getSimpleName()
            );
            return null;
         }
      }
   }

   private static MethodHandle unreflectSet(Field var0) {
      try {
         var0.setAccessible(true);
         return MethodHandles.lookup().unreflectSetter(var0);
      } catch (Throwable var4) {
         try {
            return MethodHandles.privateLookupIn(var0.getDeclaringClass(), MethodHandles.lookup()).unreflectSetter(var0);
         } catch (Throwable var3) {
            LOG.warning(
               "[reflect] setter handle unavailable for "
                  + var0.getDeclaringClass().getSimpleName()
                  + "."
                  + var0.getName()
                  + " — bare="
                  + var4.getClass().getSimpleName()
                  + " deep="
                  + var3.getClass().getSimpleName()
            );
            return null;
         }
      }
   }

   private static Object hGet(MethodHandle var0, Field var1, Object var2) throws Throwable {
      if (var0 != null) {
         return (Object)var0.invoke((Object)var2);
      } else {
         MethodHandle var3 = HGET_REPAIR.get(var1);
         if (var3 == null && !HGET_REPAIR_FAILED.contains(var1)) {
            var3 = repairGetter(var1);
            if (var3 != null) {
               HGET_REPAIR.put(var1, var3);
               LOG.warning(
                  "[reflect] hGet self-heal OK for "
                     + var1.getDeclaringClass().getSimpleName()
                     + "."
                     + var1.getName()
                     + " — direct getter cached for JVM lifetime"
               );
            } else {
               HGET_REPAIR_FAILED.add(var1);
               LOG.warning(
                  "[reflect] hGet self-heal FAILED for "
                     + var1.getDeclaringClass().getSimpleName()
                     + "."
                     + var1.getName()
                     + " — setAccessible+unreflect and Unsafe both rejected, staying on Field.get"
               );
            }
         }

         return var3 != null ? (Object)var3.invoke((Object)var2) : var1.get(var2);
      }
   }

   private static void hSet(MethodHandle var0, Field var1, Object var2, Object var3) throws Throwable {
      if (var0 != null) {
         var0.invoke((Object)var2, (Object)var3);
      } else {
         var1.set(var2, var3);
      }
   }

   private static void hSetShort(MethodHandle var0, Field var1, Object var2, short var3) throws Throwable {
      if (var0 != null) {
         var0.invoke((Object)var2, (short)var3);
      } else {
         var1.setShort(var2, var3);
      }
   }

   private static boolean shouldSelfVerify() {
      long var0 = CHUNKS_SEEN.getAndIncrement();
      return var0 < 256L || var0 % 64L == 0L;
   }

   private static void rebuildHeightmaps(Object var0, short[] var1, int var2) throws Throwable {
      Object var3 = hGet(mhChunkHmapsGet, fChunkHeightmaps, var0);
      ArrayList var4 = new ArrayList();
      ArrayList var5 = new ArrayList();
      ArrayList var6 = new ArrayList();
      ArrayList var7 = new ArrayList();

      for (Object var9 : ((Map)var3).entrySet()) {
         Object var10 = ((Entry)var9).getKey();
         Object var11 = ((Entry)var9).getValue();
         Predicate var12 = (Predicate)hGet(mhIsOpaqueGet, fIsOpaque, var11);
         boolean[] var13 = opaqueCache.computeIfAbsent(var10, var1x -> {
            boolean[] var2x = new boolean[sectionStatesById.length];

            for (int var3x = 0; var3x < var2x.length; var3x++) {
               try {
                  var2x[var3x] = sectionStatesById[var3x] != null && var12.test(sectionStatesById[var3x]);
               } catch (Throwable var5x) {
                  var2x[var3x] = false;
               }
            }

            return var2x;
         });
         var4.add(var10);
         var5.add(var11);
         long[] var14 = (long[])mGetRawData.invoke(var11);
         var6.add(new long[var14 == null ? 36 : var14.length]);
         var7.add(var13);
      }

      int var25 = var4.size();
      if (var25 != 0) {
         if (var25 <= 8) {
            byte[] var26 = new byte[sectionStatesById.length];

            for (int var29 = 0; var29 < var25; var29++) {
               boolean[] var32 = (boolean[])var7.get(var29);

               for (int var35 = 0; var35 < var26.length; var35++) {
                  if (var32[var35]) {
                     var26[var35] |= (byte)(1 << var29);
                  }
               }
            }

            int[] var30 = new int[var25];

            for (int var33 = 0; var33 < 16; var33++) {
               for (int var36 = 0; var36 < 16; var36++) {
                  int var38 = (var36 << 4) + var33;
                  int var40 = 0;
                  int var15 = var25;

                  for (int var16 = 383; var16 >= 0 && var15 > 0; var16--) {
                     short var17 = var1[(var16 << 8) + var38];
                     if (var17 != 0) {
                        for (int var18 = var26[var17] & ~var40 & 0xFF; var18 != 0; var15--) {
                           int var19 = Integer.numberOfTrailingZeros(var18);
                           var18 &= var18 - 1;
                           var30[var19] = var16 + 1;
                           var40 |= 1 << var19;
                        }
                     }
                  }

                  int var44 = var33 * 16 + var36;
                  long var47 = var44 * 9L;
                  int var49 = (int)(var47 >> 6);
                  int var20 = (int)(var47 & 63L);

                  for (int var21 = 0; var21 < var25; var21++) {
                     long var22 = var30[var21];
                     long[] var24 = (long[])var6.get(var21);
                     var24[var49] |= var22 << var20;
                     if (var20 + 9 > 64) {
                        var24[var49 + 1] = var24[var49 + 1] | var22 >>> 64 - var20;
                     }
                  }
               }
            }
         } else {
            for (int var27 = 0; var27 < var25; var27++) {
               boolean[] var31 = (boolean[])var7.get(var27);
               long[] var34 = (long[])var6.get(var27);

               for (int var37 = 0; var37 < 16; var37++) {
                  for (int var39 = 0; var39 < 16; var39++) {
                     int var41 = 0;

                     for (int var42 = 383; var42 >= 0; var42--) {
                        short var45 = var1[(var42 << 8) + (var39 << 4) + var37];
                        if (var45 != 0 && var31[var45]) {
                           var41 = var42 + 1;
                           break;
                        }
                     }

                     int var43 = var37 * 16 + var39;
                     long var46 = var43 * 9L;
                     int var48 = (int)(var46 >> 6);
                     int var50 = (int)(var46 & 63L);
                     var34[var48] |= (long)var41 << var50;
                     if (var50 + 9 > 64) {
                        var34[var48 + 1] = var34[var48 + 1] | (long)var41 >>> 64 - var50;
                     }
                  }
               }
            }
         }

         for (int var28 = 0; var28 < var25; var28++) {
            mSetRawData.invoke(var5.get(var28), var0, var4.get(var28), var6.get(var28));
         }
      }
   }

   private static String verifyChunk(ChunkData var0, int var1, int var2, short[] var3) {
      Material[] var4 = GenStats.MATERIALS;
      Random var5 = new Random(12648430L);

      for (int var6 = 0; var6 < 64; var6++) {
         int var7 = var5.nextInt(98304);
         int var8 = var7 >> 8;
         int var9 = var7 >> 4 & 15;
         int var10 = var7 & 15;
         short var11 = var3[var7];
         if (var11 >= var4.length) {
            BlockData var12 = bdataById != null && var11 < bdataById.length ? bdataById[var11] : null;
            BlockData var13 = var0.getBlockData(var10, var8 + var1, var9);
            if (var12 == null || !var12.equals(var13)) {
               return "want=" + var12 + " got=" + var13 + " at x=" + var10 + " y=" + (var8 + var1) + " z=" + var9 + " outIdx=" + var7;
            }
         } else {
            Material var14 = var11 == 0 ? Material.AIR : var4[var11];
            Material var15 = var0.getType(var10, var8 + var1, var9);
            if (var14 != var15) {
               return "want=" + var14 + " got=" + var15 + " at x=" + var10 + " y=" + (var8 + var1) + " z=" + var9 + " outIdx=" + var7;
            }
         }
      }

      return null;
   }

   // cont-170 PACK lane scratch: reused per worker thread. The table refs
   // (globalId, bits) are immutable snapshots — extendPalette publishes fresh
   // arrays instead of mutating in place.
   private static final class PackScratch {
      final int[] secMeta = new int[24 * 4];
      final int[] counters = new int[24 * 4];
      final int[] palIds = new int[24 * 16];
      final int[] tickOff = new int[24];
      long[] words = new long[24 * 683];
      short[] tickPos = new short[8192];
      long[] hmapWords = new long[8 * 36];
      byte[] known = new byte[0];
      byte[] opaque = new byte[0];
      byte[] matTickingB = new byte[0];
      byte[] matFluidTickingB = new byte[0];
      byte[] matSpecialB = new byte[0];
      int[] globalId;
      int globalBits;
      final Object[] hmapTypes = new Object[8];
      final Object[] hmapHms = new Object[8];
      int nHmap;
   }

   /// Snapshot the id tables + fused heightmap opaque masks for ONE pack
   /// call. Reads the CURRENT static table refs (extendPalette replaces the
   /// arrays atomically; the old ones are never mutated) — consistent view,
   /// immune to the layoutBulk stale-length AIOOBE race. Returns null when
   /// the pack lane cannot run for this chunk (legacy layout is used).
   private static volatile boolean packSkipLogged;
   private static volatile long packSkipCount;

   private static CrusstyChunkGenerator.PackScratch tryBuildPackTables(ChunkData var0) {
      CrusstyChunkGenerator.PackScratch ps = PACK_SCRATCH.get();
      try {
         if (buildPackTables(var0, ps) != 0) {
            packSkipCount++;
            if (!packSkipLogged) {
               packSkipLogged = true;
               LOG.warning("[pack] lane skipped: bulkReady=" + bulkReady + " bulkBroken=" + bulkBroken
                  + " reason=" + bulkFailReason + " (skips will be counted, first log only)");
            }
            return null;
         }
         return ps;
      } catch (Throwable var4) {
         packSkipCount++;
         if (!packSkipLogged) {
            packSkipLogged = true;
            LOG.warning("[pack] lane skipped (throw): " + var4);
         }
         return null;
      }
   }

   private static int buildPackTables(ChunkData var0, CrusstyChunkGenerator.PackScratch ps) throws Throwable {
      if (!bulkReady || bulkBroken) {
         return 1;
      }
      Object[] ssb = sectionStatesById;
      boolean[] mt = matTicking;
      boolean[] mf = matFluidTicking;
      boolean[] ms = matSpecial;
      int[] gid = globalIdById;
      if (ssb == null || mt == null || mf == null || ms == null || gid == null || airState == null) {
         return 1;
      }
      int n = ssb.length;
      if (ps.known.length < n) {
         ps.known = new byte[n];
         ps.opaque = new byte[n];
         ps.matTickingB = new byte[n];
         ps.matFluidTickingB = new byte[n];
         ps.matSpecialB = new byte[n];
      } else {
         Arrays.fill(ps.known, 0, n, (byte)0);
         Arrays.fill(ps.opaque, 0, n, (byte)0);
         Arrays.fill(ps.matTickingB, 0, n, (byte)0);
         Arrays.fill(ps.matFluidTickingB, 0, n, (byte)0);
         Arrays.fill(ps.matSpecialB, 0, n, (byte)0);
      }
      for (int i = 0; i < n; i++) {
         ps.known[i] = ssb[i] != null ? (byte)1 : (byte)0;
         ps.matTickingB[i] = (byte)(i < mt.length && mt[i] ? 1 : 0);
         ps.matFluidTickingB[i] = (byte)(i < mf.length && mf[i] ? 1 : 0);
         ps.matSpecialB[i] = (byte)(i < ms.length && ms[i] ? 1 : 0);
      }
      ps.globalId = gid;
      ps.globalBits = globalBits;
      // fused heightmap opaque masks (rebuildHeightmaps fused branch, <= 8)
      Object handle = mGetHandle.invoke(var0);
      Object hmap = hGet(mhChunkHmapsGet, fChunkHeightmaps, handle);
      if (!(hmap instanceof Map)) {
         return 1;
      }
      int t = 0;
      for (Map.Entry<?, ?> e : ((Map<?, ?>)hmap).entrySet()) {
         if (t >= 8) {
            return 1;
         }
         Object type = e.getKey();
         Object hmv = e.getValue();
         if (hmv == null) {
            return 1;
         }
         boolean[] oc = opaqueCache.computeIfAbsent(type, k -> {
            try {
               @SuppressWarnings("rawtypes")
               Predicate pred = (Predicate)hGet(mhIsOpaqueGet, fIsOpaque, hmv);
               boolean[] arr = new boolean[n];
               for (int i = 0; i < n; i++) {
                  try {
                     arr[i] = ssb[i] != null && pred.test(ssb[i]);
                  } catch (Throwable tt) {
                     arr[i] = false;
                  }
               }
               return arr;
            } catch (Throwable tt) {
               return new boolean[n];
            }
         });
         byte bit = (byte)(1 << t);
         for (int i = 0; i < n; i++) {
            if (i < oc.length && oc[i]) {
               ps.opaque[i] |= bit;
            }
         }
         ps.hmapTypes[t] = type;
         ps.hmapHms[t] = hmv;
         t++;
      }
      ps.nHmap = t;
      return 0;
   }

   // cont-170: layoutBulk replacement driven by the Rust pack output. Every
   // section is one of: 0 = all-air (skip, BULK_AIR), 2 = linear palette
   // (<= 15 distinct + air), 3 = global packed words, 4 = per-block fallback
   // (mGetAndSetUnch loop, counters recomputed) — the exact layoutBulk paths
   // with the scans/packing loops already done in Rust. Heightmaps: raw
   // words per type written via Heightmap.setRawData (rebuildHeightmaps
   // replaced). Self-verify + bulkBroken semantics preserved.
   // cont-203 A9: build the Prebuilt payload for ONE cached fill on the
   // DRIVER thread (prewarm span). Runs the native packSections with the
   // STATIC id tables (no chunk objects — the hmap opaque masks come from
   // the opaqueCache the warmup serves populated) and constructs the
   // per-section PaletteData + ticking-list objects OFF the window. The
   // serve then attaches (hSet only). Null = prebuild unavailable (the serve
   // falls back to the pack path). Kill-switch CRUS_PREBUILT=0.
   private static CrusstyChunkGenerator.Prebuilt tryPrebuild(short[] cells) {
      if (!PREBUILT_ON || !bulkReady || bulkBroken) {
         return null;
      }
      if (mhTickingListSet == null || tickListCtor == null) {
         return null;
      }
      Object[] ssb = sectionStatesById;
      boolean[] mt = matTicking;
      boolean[] mf = matFluidTicking;
      boolean[] ms = matSpecial;
      int[] gid = globalIdById;
      if (ssb == null || mt == null || mf == null || ms == null || gid == null || airState == null) {
         return null;
      }
      try {
         CrusstyChunkGenerator.PackScratch ps = PACK_SCRATCH.get();
         int n = ssb.length;
         if (ps.known.length < n) {
            ps.known = new byte[n];
            ps.opaque = new byte[n];
            ps.matTickingB = new byte[n];
            ps.matFluidTickingB = new byte[n];
            ps.matSpecialB = new byte[n];
         } else {
            Arrays.fill(ps.known, 0, n, (byte) 0);
            Arrays.fill(ps.opaque, 0, n, (byte) 0);
            Arrays.fill(ps.matTickingB, 0, n, (byte) 0);
            Arrays.fill(ps.matFluidTickingB, 0, n, (byte) 0);
            Arrays.fill(ps.matSpecialB, 0, n, (byte) 0);
         }
         for (int i = 0; i < n; i++) {
            ps.known[i] = ssb[i] != null ? (byte) 1 : (byte) 0;
            ps.matTickingB[i] = (byte) (i < mt.length && mt[i] ? 1 : 0);
            ps.matFluidTickingB[i] = (byte) (i < mf.length && mf[i] ? 1 : 0);
            ps.matSpecialB[i] = (byte) (i < ms.length && ms[i] ? 1 : 0);
         }
         // cont-203 A9 LATENT PACK FIX: cell id 0 = air (the layoutBulk skips
         // short 0); the id-0 slot must NOT be "known" or the pack scan puts
         // air into palette slot 1 and every section encodes as full linear
         // (nonEmpty=4096, mode 2, no air sections). The serve-side
         // buildPackTables carries the same formula but the pack lane never
         // ran under the canon protocol (PK263 is the Gen263 router, not the
         // layout pack) — the bug was latent there too.
         ps.known[0] = 0;
         ps.globalId = gid;
         ps.globalBits = globalBits;
         // fused hmap masks from the opaqueCache (populated by the warmup
         // serves; the hmap TYPES are the standard full-chunk set)
         int t = 0;
         int nh = 0;
         for (Map.Entry<?, ?> e : opaqueCache.entrySet()) {
            if (t >= 8) {
               break;
            }
            boolean[] oc = (boolean[]) e.getValue();
            if (oc == null || oc.length < n) {
               continue;
            }
            for (int i = 0; i < n; i++) {
               if (oc[i]) {
                  ps.opaque[i] |= (byte) (1 << t);
               }
            }
            ps.hmapTypes[t] = e.getKey();
            ps.hmapHms[t] = null; // no chunk objects on the driver thread
            t++;
            nh = t;
         }
         ps.nHmap = nh;
         if (ChunkGenNative.packSections(
            cells, ps.globalBits, ps.globalId, ps.matTickingB, ps.matFluidTickingB,
            ps.matSpecialB, ps.known, ps.opaque, ps.hmapWords, ps.secMeta,
            ps.words, ps.palIds, ps.counters, ps.tickPos, ps.tickOff
         ) != 0) {
            ps.nHmap = 0;
            return null;
         }
         if (!PREBUILT_DBG) {
            PREBUILT_DBG = true;
            StringBuilder sb = new StringBuilder("[prebuilt-dbg] secMeta[0..16]:");
            for (int i = 0; i < 16; i++) {
               sb.append(' ').append(ps.secMeta[i]);
            }
            sb.append(" counters[0..8]:");
            for (int i = 0; i < 8; i++) {
               sb.append(' ').append(ps.counters[i]);
            }
            sb.append(" nHmap=").append(nh);
            LOG.warning(sb.toString());
         }

         CrusstyChunkGenerator.Prebuilt pb = new CrusstyChunkGenerator.Prebuilt(
            Arrays.copyOfRange(ps.hmapWords, 0, nh * 36),
            Arrays.copyOfRange(ps.hmapTypes, 0, nh),
            nh
         );
         int wOff = 0;
         int sN = 24;
         for (int s = 0; s < sN; s++) {
            int mode = ps.secMeta[s * 4];
            int palCount = ps.secMeta[s * 4 + 1];
            int wordCount = ps.secMeta[s * 4 + 2];
            int tickLen = ps.secMeta[s * 4 + 3];
            int na = ps.counters[s * 4];
            int ti = ps.counters[s * 4 + 1];
            int fl = ps.counters[s * 4 + 2];
            int sp = ps.counters[s * 4 + 3];
            pb.mode[s] = (byte) (mode == 0 ? 0 : mode);
            pb.nonEmpty[s] = (short) na;
            pb.tickCnt[s] = (short) ti;
            pb.fluidCnt[s] = (short) fl;
            pb.specCnt[s] = (short) sp;
            if (mode == 0) {
               wOff += wordCount;
               continue;
            }
            if (mode == 3) {
               Object storage = ctorSimpleBit.newInstance(ps.globalBits, 4096, Arrays.copyOfRange(ps.words, wOff, wOff + wordCount));
               pb.palData[s] = ctorData.newInstance(cfgGlobal, storage, globalPaletteObj);
            } else if (mode == 2) {
               Object[] pal = new Object[palCount + 1];
               pal[0] = airState;
               boolean broken = airState == null;
               for (int i = 0; i < palCount; i++) {
                  int pid = ps.palIds[s * 16 + i];
                  Object st = pid >= 0 && pid < sectionStatesById.length ? sectionStatesById[pid] : null;
                  pal[i + 1] = st;
                  if (st == null) {
                     broken = true;
                  }
               }
               if (!broken) {
                  Object var71 = mPalCreate263
                     ? mPalCreate.invoke(factoryLinear, linearBits, Arrays.asList(pal))
                     : null;
                  if (var71 == null) {
                     broken = true;
                  } else {
                     Object storage = ctorSimpleBit.newInstance(4, 4096, Arrays.copyOfRange(ps.words, wOff, wOff + wordCount));
                     pb.palData[s] = ctorData.newInstance(cfgLinear, storage, var71);
                  }
               }
            }
            if (pb.palData[s] == null) {
               pb.mode[s] = 4; // broken: the serve falls back per-section
            }
            wOff += wordCount;
            if (tickLen > 0) {
               Object list = tickListCtor.newInstance();
               int off = ps.tickOff[s];
               for (int i = 0; i < tickLen; i++) {
                  mTickingAdd.invoke(list, ps.tickPos[off + i]);
               }
               pb.tickList[s] = list;
            }
         }
         return pb;
      } catch (Throwable pbT) {
         return null;
      }
   }

   // cont-203 A9: the serve-side attach of a Prebuilt payload — per section:
   // hSet the prebuilt palette data + the ticking list + the 4 counters; the
   // hmap raw words set into the chunk's own heightmap objects. Broken
   // sections (mode 4) fall back to the per-block setAndUnchecked path.
   private static void layoutPrebuilt(ChunkData var0, int var1, int var2, short[] var3, CrusstyChunkGenerator.Prebuilt pb) {
      long setup0 = System.nanoTime();
      try {
         Object var9 = mGetHandle.invoke(var0);
         Object[] var10 = (Object[]) mGetSectionsAcc.invoke(var9);
         if (var10 == null || var10.length == 0 || bulkRegistryObj == null) {
            layoutV1(var0, var1, var2, var3, GenStats.MATERIALS);
            return;
         }
         GenStats.LAY_SETUP_TOTAL.addAndGet(System.nanoTime() - setup0);
         long sec0 = System.nanoTime();
         int sN = Math.min(var10.length, 24);
         for (int s = 0; s < sN; s++) {
            Object var16 = var10[s];
            byte mode = pb.mode[s];
            if (mode == 0) {
               GenStats.BULK_AIR.incrementAndGet();
               continue;
            }
            if (var16 == null) {
               continue;
            }
            boolean ok = false;
            if (pb.palData[s] != null) {
               Object var51 = hGet(mhBulkStatesGet, bulkFieldStates, var16);
               if (var51 != null) {
                  hSet(mhPalDataSet, fPalData, var51, pb.palData[s]);
                  ok = true;
               }
            }
            if (!ok) {
               // per-section fallback (the layoutBulk per-block path on the
               // fly — the material counters recomputed exactly as it does)
               int base = s * 4096;
               int na = 0;
               int ti = 0;
               int fl = 0;
               int sp = 0;
               try {
                  for (int var63 = 0; var63 < 4096; var63++) {
                     short var68 = var3[base + var63];
                     if (var68 != 0) {
                        Object var72 = var68 > 0 && (var68 & 0xFFFF) < ssbSnapLen() ? ssbSnapAt(var68 & 0xFFFF) : null;
                        if (var72 != null) {
                           mGetAndSetUnch.invoke(var16, var63 & 15, var63 >> 8, var63 >> 4 & 15, var72);
                           na++;
                           if (var68 < matTicking.length && matTicking[var68]) {
                              ti++;
                           }
                           if (var68 < matFluidTicking.length && matFluidTicking[var68]) {
                              fl++;
                           }
                           if (var68 < matSpecial.length && matSpecial[var68]) {
                              sp++;
                           }
                        }
                     }
                  }
                  ok = na > 0;
               } catch (Throwable fbT) {
                  ok = false;
               }
               if (ok) {
                  pb.nonEmpty[s] = (short) na;
                  pb.tickCnt[s] = (short) ti;
                  pb.fluidCnt[s] = (short) fl;
                  pb.specCnt[s] = (short) sp;
                  pb.tickList[s] = null;
               }
            }
            hSetShort(mhNonEmptySet, fNonEmpty, var16, pb.nonEmpty[s]);
            hSetShort(mhTickingBlockSet, fTickingBlock, var16, pb.tickCnt[s]);
            hSetShort(mhTickingFluidSet, fTickingFluid, var16, pb.fluidCnt[s]);
            hSetShort(mhSpecialSet, fSpecial, var16, pb.specCnt[s]);
            if (pb.tickList[s] != null) {
               hSet(mhTickingListSet, fTickingList, var16, pb.tickList[s]);
            } else if (pb.tickCnt[s] > 0) {
               Object var64 = hGet(mhTickingListGet, fTickingList, var16);
               // fallback path lost the index list — leave the section's list
               // as the pipeline created it (the deco apply re-adds on write)
            }
            if (mode == 1) {
               GenStats.BULK_FILLED.incrementAndGet();
            } else if (mode == 4) {
               GenStats.BULK_MIXED.incrementAndGet();
            } else {
               GenStats.BULK_MIXED.incrementAndGet();
            }
         }
         GenStats.LAY_SEC_TOTAL.addAndGet(System.nanoTime() - sec0);
         long var47 = System.nanoTime();
         if (pb.nHmap > 0) {
            Object hmap = hGet(mhChunkHmapsGet, fChunkHeightmaps, var9);
            if (hmap instanceof Map<?, ?> hm) {
               for (int t = 0; t < pb.nHmap; t++) {
                  Object hmv = ((Map<?, ?>) hm).get(pb.hmapTypes[t]);
                  if (hmv != null) {
                     mSetRawData.invoke(hmv, var9, pb.hmapTypes[t],
                        Arrays.copyOfRange(pb.hmapWords, t * 36, (t + 1) * 36));
                  }
               }
            }
         }
         // cont-203 A9 verify: re-run the legacy rebuildHeightmaps and compare
         // the raw words — any mismatch = the prebuilt hmap path diverges
         // (diag-gated; rebuildHeightmaps recomputes AND re-sets, so the
         // mismatch is only DIAGNOSTIC, the chunk self-heals).
         if (PREBUILT_VERIFY) {
            long var45 = System.nanoTime();
            rebuildHeightmaps(var9, var3, var1);
            GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - var45);
            Object hmap = hGet(mhChunkHmapsGet, fChunkHeightmaps, var9);
            if (hmap instanceof Map<?, ?> hm) {
               for (int t = 0; t < pb.nHmap; t++) {
                  Object hmv = ((Map<?, ?>) hm).get(pb.hmapTypes[t]);
                  if (hmv == null) {
                     continue;
                  }
                  long[] mine = Arrays.copyOfRange(pb.hmapWords, t * 36, (t + 1) * 36);
                  long[] now = (long[]) mGetRawData.invoke(hmv);
                  if (now != null && !Arrays.equals(mine, now)) {
                     int bad = 0;
                     for (int i = 0; i < 36; i++) {
                        if (mine[i] != now[i]) {
                           bad++;
                        }
                     }
                     HMAP_MISMATCH.incrementAndGet();
                     if (HMAP_MISMATCH.get() <= 6L) {
                        LOG.warning("PREBUILT-HMAP-MISMATCH type=" + pb.hmapTypes[t]
                           + " badWords=" + bad + "/36");
                     }
                  }
               }
            }
         }
         GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - var47);
      } catch (Throwable var44) {
         bulkBroken = true;
         bulkFailReason = "prebuilt " + var44;
         LOG.warning("prebuilt layout failed, repairing via bulk: " + var44);
         layoutBulk(var0, var1, var2, var3, GenStats.MATERIALS);
      }
   }

   // the ssb snapshot accessors (the prebuilt fallback reads the CURRENT
   // table — the palette objects were built against the table snapshot, so
   // the fallback only fires for sections the prebuild could not encode)
   private static int ssbSnapLen() {
      Object[] ssb = sectionStatesById;
      return ssb == null ? 0 : ssb.length;
   }

   private static Object ssbSnapAt(int idx) {
      Object[] ssb = sectionStatesById;
      return ssb == null || idx < 0 || idx >= ssb.length ? null : ssb[idx];
   }

   private static void layoutPack(ChunkData var0, int var1, int var2, short[] var3, CrusstyChunkGenerator.PackScratch ps) {
      long setup0 = System.nanoTime();
      try {
         Object var9 = mGetHandle.invoke(var0);
         Object[] var10 = (Object[])mGetSectionsAcc.invoke(var9);
         if (var10 == null || var10.length == 0 || bulkRegistryObj == null) {
            layoutV1(var0, var1, var2, var3, GenStats.MATERIALS);
            return;
         }

         GenStats.LAY_SETUP_TOTAL.addAndGet(System.nanoTime() - setup0);
         long sec0 = System.nanoTime();
         int wOff = 0;
         int sN = Math.min(var10.length, 24);

         for (int s = 0; s < sN; s++) {
            Object var16 = var10[s];
            int mode = ps.secMeta[s * 4];
            int palCount = ps.secMeta[s * 4 + 1];
            int wordCount = ps.secMeta[s * 4 + 2];
            int tickLen = ps.secMeta[s * 4 + 3];
            int na = ps.counters[s * 4];
            int ti = ps.counters[s * 4 + 1];
            int fl = ps.counters[s * 4 + 2];
            int sp = ps.counters[s * 4 + 3];
            if (mode == 0) {
               GenStats.BULK_AIR.incrementAndGet();
               continue;
            }
            if (var16 == null) {
               wOff += wordCount;
               continue;
            }
            Object var51 = hGet(mhBulkStatesGet, bulkFieldStates, var16);
            boolean var52 = false;
            long t0 = System.nanoTime();
            byte var28 = (byte)mode;
            try {
               if (mode == 3) {
                  Object var81 = ctorSimpleBit.newInstance(ps.globalBits, 4096, Arrays.copyOfRange(ps.words, wOff, wOff + wordCount));
                  Object var84 = ctorData.newInstance(cfgGlobal, var81, globalPaletteObj);
                  hSet(mhPalDataSet, fPalData, var51, var84);
                  var52 = true;
               } else if (mode == 2) {
                  Object[] pal = new Object[palCount + 1];
                  pal[0] = airState;
                  boolean broken = airState == null;
                  for (int i = 0; i < palCount; i++) {
                     int pid = ps.palIds[s * 16 + i];
                     Object st = pid >= 0 && pid < sectionStatesById.length ? sectionStatesById[pid] : null;
                     pal[i + 1] = st;
                     if (st == null) {
                        broken = true;
                     }
                  }
                  if (!broken) {
                     Object var71 = mPalCreate263
                        ? mPalCreate.invoke(factoryLinear, linearBits, Arrays.asList(pal))
                        : mPalCreate.invoke(factoryLinear, linearBits, bulkRegistryObj, var51, Arrays.asList(pal));
                     Object var67 = ctorSimpleBit.newInstance(4, 4096, Arrays.copyOfRange(ps.words, wOff, wOff + wordCount));
                     Object var77 = ctorData.newInstance(cfgLinear, var67, var71);
                     hSet(mhPalDataSet, fPalData, var51, var77);
                     var52 = true;
                  }
               }
               // mode 4: per-block fallback path below (Rust signalled a
               // section it could not pack — unknown ids, Java catch-branch
               // semantics)
            } catch (Throwable packT) {
               var52 = false;
            }
            wOff += wordCount;
            if (!var52) {
               var28 = 4;
               na = 0;
               ti = 0;
               fl = 0;
               sp = 0;
               int base = s * 4096;
               for (int var63 = 0; var63 < 4096; var63++) {
                  short var68 = var3[base + var63];
                  if (var68 != 0) {
                     Object var72 = var68 < sectionStatesById.length ? sectionStatesById[var68] : null;
                     if (var72 != null) {
                        mGetAndSetUnch.invoke(var51, var63 & 15, var63 >> 8, var63 >> 4 & 15, var72);
                        na++;
                        if (var68 < matTicking.length && matTicking[var68]) {
                           ti++;
                        }
                        if (var68 < matFluidTicking.length && matFluidTicking[var68]) {
                           fl++;
                        }
                        if (var68 < matSpecial.length && matSpecial[var68]) {
                           sp++;
                        }
                     }
                  }
               }
            }
            hSetShort(mhNonEmptySet, fNonEmpty, var16, (short)na);
            hSetShort(mhTickingBlockSet, fTickingBlock, var16, (short)ti);
            hSetShort(mhTickingFluidSet, fTickingFluid, var16, (short)fl);
            hSetShort(mhSpecialSet, fSpecial, var16, (short)sp);
            if (ti > 0) {
               Object var64 = hGet(mhTickingListGet, fTickingList, var16);
               int off = ps.tickOff[s];
               for (int i = 0; i < tickLen; i++) {
                  mTickingAdd.invoke(var64, ps.tickPos[off + i]);
               }
            }
            if (var28 == 1) {
               GenStats.BULK_FILLED.incrementAndGet();
            } else if (var28 == 4) {
               if (uniform2(var3, s * 4096)) {
                  GenStats.BULK_FILLED.incrementAndGet();
               } else {
                  GenStats.BULK_MIXED.incrementAndGet();
               }
            } else {
               GenStats.BULK_MIXED.incrementAndGet();
            }
            GenStats.LAY_PATH_NS[var28].addAndGet(System.nanoTime() - t0);
            GenStats.LAY_PATH_COUNT[var28].incrementAndGet();
         }

         GenStats.LAY_SEC_TOTAL.addAndGet(System.nanoTime() - sec0);
         long var47 = System.nanoTime();
         boolean hmapVerify = shouldSelfVerify();
         if (ps.nHmap > 0 && PACK_HMAP) {
            for (int t = 0; t < ps.nHmap; t++) {
               mSetRawData.invoke(ps.hmapHms[t], var9, ps.hmapTypes[t], Arrays.copyOfRange(ps.hmapWords, t * 36, (t + 1) * 36));
            }
         }
         GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - var47);
         if (hmapVerify && ps.nHmap > 0) {
            // cont-170 hmap cross-check: re-run the legacy rebuildHeightmaps
            // on the verify chunk — it recomputes AND re-sets the raw words,
            // so a port bug self-heals here while the mismatch is logged.
            // Every run with HMAP-MISMATCH lines = Rust port bug (must be 0).
            long var45 = System.nanoTime();
            rebuildHeightmaps(var9, var3, var1);
            GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - var45);
            for (int t = 0; t < ps.nHmap; t++) {
               long[] mine = Arrays.copyOfRange(ps.hmapWords, t * 36, (t + 1) * 36);
               long[] now = (long[])mGetRawData.invoke(ps.hmapHms[t]);
               if (now != null && !Arrays.equals(mine, now)) {
                  HMAP_MISMATCH.incrementAndGet();
                  if (HMAP_MISMATCH.get() <= 3L) {
                     LOG.warning("HMAP-MISMATCH n=" + HMAP_MISMATCH.get() + " type=" + ps.hmapTypes[t]);
                  }
               }
            }
         }
         String var48 = null;
         if (shouldSelfVerify()) {
            long var49 = System.nanoTime();
            var48 = verifyChunk(var0, var1, var2, var3);
            GenStats.LAY_VER_TOTAL.addAndGet(System.nanoTime() - var49);
         }

         if (var48 != null) {
            bulkBroken = true;
            bulkFailReason = "verify " + var48;
            LOG.warning("bulk layout self-check failed, repairing chunk via v1: " + var48);
            layoutFull(var0, var1, var2, var3, GenStats.MATERIALS);
            return;
         }
      } catch (Throwable var46) {
         bulkBroken = true;
         bulkFailReason = "runtime " + var46.getClass().getSimpleName() + ": " + var46.getMessage();
         LOG.warning("pack layout failed once, disabling: " + var46);
         layoutV1(var0, var1, var2, var3, GenStats.MATERIALS);
      }
   }

   private static void layoutFull(ChunkData var0, int var1, int var2, short[] var3, Material[] var4) {
      int var5 = 0;

      for (int var6 = 0; var6 < var2; var6++) {
         for (int var7 = 0; var7 < 16; var7++) {
            for (int var8 = 0; var8 < 16; var8++) {
               short var9 = var3[var5++];
               if (var9 < var4.length) {
                  Material var10 = var9 == 0 ? Material.AIR : var4[var9];
                  if (var10 != null) {
                     var0.setBlock(var8, var6 + var1, var7, var10);
                  }
               } else {
                  BlockData var11 = bdataById != null && var9 < bdataById.length ? bdataById[var9] : null;
                  if (var11 != null) {
                     var0.setRegion(var8, var6 + var1, var7, var8, var6 + var1, var7, var11);
                  }
               }
            }
         }
      }
   }

   static void freeAll() {
      for (CrusstyChunkGenerator.CtxPool var1 : POOLS.values()) {
         var1.freeAll();
      }

      POOLS.clear();
      CTX.clear();
      LOCKS.clear();
      SEA_CACHE.clear();
      DECO_POOL = null;
   }

   private static boolean initBeard() {
      synchronized (BEARD_LOCK) {
         if (!beardReady && !beardBroken) {
            try {
               cChunkPos = Class.forName("net.minecraft.world.level.ChunkPos");
               cStructureStart = Class.forName("net.minecraft.world.level.levelgen.structure.StructureStart");
               cStructurePiece = Class.forName("net.minecraft.world.level.levelgen.structure.StructurePiece");
               cPoolPiece = Class.forName("net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece");
               cBoundingBox = Class.forName("net.minecraft.world.level.levelgen.structure.BoundingBox");
               cJunction = Class.forName("net.minecraft.world.level.levelgen.structure.pools.JigsawJunction");
               cStructure = Class.forName("net.minecraft.world.level.levelgen.structure.Structure");
               cChunkStatus = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus");
               ctorChunkPos = cChunkPos.getConstructor(int.class, int.class);
               mWorldHandle = Class.forName("org.bukkit.craftbukkit.CraftWorld").getMethod("getHandle");
               Class var1 = Class.forName("net.minecraft.server.level.ServerLevel");
               mWorldChunkSource = var1.getMethod("getChunkSource");
               Class var2 = Class.forName("net.minecraft.server.level.ServerChunkCache");
               mGetChunkAtIfLoaded = var2.getMethod("getChunkAtIfLoadedImmediately", int.class, int.class);
               Class var3 = Class.forName("net.minecraft.world.level.chunk.ChunkAccess");
               mGetAllRefs = var3.getMethod("getAllReferences");
               mGetStartForStructure = var3.getMethod("getStartForStructure", cStructure);
               mGetChunkFull = var2.getMethod("getChunk", int.class, int.class, cChunkStatus, boolean.class);
               mTerrainAdapt = cStructure.getMethod("terrainAdaptation");
               mStartGetPieces = cStructureStart.getMethod("getPieces");
               mStartIsValid = cStructureStart.getMethod("isValid");
               mPieceGetBox = cStructurePiece.getMethod("getBoundingBox");
               mPieceIsClose = cStructurePiece.getMethod("isCloseToChunk", cChunkPos, int.class);
               mPoolGetElement = cPoolPiece.getMethod("getElement");
               mElementProjection = mPoolGetElement.getReturnType().getMethod("getProjection");
               mPoolGetDelta = cPoolPiece.getMethod("getGroundLevelDelta");
               mBoxMinX = cBoundingBox.getMethod("minX");
               mBoxMinY = cBoundingBox.getMethod("minY");
               mBoxMinZ = cBoundingBox.getMethod("minZ");
               mBoxMaxX = cBoundingBox.getMethod("maxX");
               mBoxMaxY = cBoundingBox.getMethod("maxY");
               mBoxMaxZ = cBoundingBox.getMethod("maxZ");
               mJGetSX = cJunction.getMethod("getSourceX");
               mJGetGY = cJunction.getMethod("getSourceGroundY");
               mJGetSZ = cJunction.getMethod("getSourceZ");
               mGetJunctions = cPoolPiece.getMethod("getJunctions");
               beardReady = true;
               LOG.info("beardifier bridge ready (vanilla structure terrain adaptation)");
            } catch (Throwable var5) {
               beardBroken = true;
               LOG.warning("beardifier bridge unavailable (structure terrain adaptation off): " + var5);
            }

            return beardReady;
         } else {
            return beardReady;
         }
      }
   }

   private static int[] collectBeard(WorldInfo var0, int var1, int var2, ChunkData var3) {
      if (beardBroken) {
         return EMPTY_BEARD;
      } else if (!beardReady && !initBeard()) {
         return EMPTY_BEARD;
      } else {
         try {
            World var4 = Bukkit.getWorld(var0.getName());
            if (var4 == null) {
               return EMPTY_BEARD;
            } else {
               Object var47 = mWorldHandle.invoke(var4);
               Object var48 = mWorldChunkSource.invoke(var47);
               if (weakChunkField.get(var3) instanceof WeakReference var50) {
                  Object var9 = var50.get();
                  if (var9 == null) {
                     return EMPTY_BEARD;
                  } else if (mGetAllRefs.invoke(var9) instanceof Map<?, ?> var11m && !var11m.isEmpty()) {
                     Map<String, List<Long>> var11 = (Map<String, List<Long>>)var11m;
                     Object var12 = ctorChunkPos.newInstance(var1, var2);
                     Object var13 = cChunkStatus.getField("STRUCTURE_STARTS").get(null);
                     int[] var14 = BEARD_BUF.get();
                     int var15 = 2;
                     int var16 = 0;
                     int var17 = 0;

                     for (Map.Entry<String, List<Long>> var19 : var11.entrySet()) {
                        Object var20 = var19.getKey();
                        Object var21 = mTerrainAdapt.invoke(var20);
                        if (var21 != null && !var21.toString().equals("NONE")) {
                           Object var22 = var19.getValue();
                           if (var22 instanceof Iterable) {
                              for (Object var25 : (Iterable)var22) {
                                 long var26 = (Long)var25;
                                 int var28 = (int)(var26 & 4294967295L);
                                 int var29 = (int)(var26 >> 32);
                                 Object var30 = BEARD_BLOCK
                                    ? mGetChunkFull.invoke(
                                       var48, var28, var29,
                                       cChunkStatus.getField("STRUCTURE_STARTS").get(null), Boolean.TRUE
                                    )
                                    : mGetChunkAtIfLoaded.invoke(var48, var28, var29);
                                 if (var30 != null) {
                                    Object var31 = mGetStartForStructure.invoke(var30, var20);
                                    if (var31 != null && (Boolean)mStartIsValid.invoke(var31)) {
                                       Object var32 = mStartGetPieces.invoke(var31);
                                       if (var32 instanceof List) {
                                          for (Object var35 : (List)var32) {
                                             if ((Boolean)mPieceIsClose.invoke(var35, var12, 12)) {
                                                Object var36 = mPieceGetBox.invoke(var35);
                                                int var37 = 0;
                                                Object var38 = null;
                                                if (cPoolPiece.isInstance(var35)) {
                                                   Object var39 = mPoolGetElement.invoke(var35);
                                                   Object var40 = mElementProjection.invoke(var39);
                                                   if (var40 != null && var40.toString().equals("RIGID")) {
                                                      var37 = (Integer)mPoolGetDelta.invoke(var35);
                                                   } else {
                                                      var38 = mGetJunctions.invoke(var35);
                                                   }
                                                }

                                                if (var38 == null && cPoolPiece.isInstance(var35)) {
                                                   var38 = mGetJunctions.invoke(var35);
                                                }

                                                if (var15 + 8 > var14.length) {
                                                   var14 = Arrays.copyOf(var14, var14.length * 2);
                                                   BEARD_BUF.set(var14);
                                                }

                                                var14[var15++] = (Integer)mBoxMinX.invoke(var36);
                                                var14[var15++] = (Integer)mBoxMinY.invoke(var36);
                                                var14[var15++] = (Integer)mBoxMinZ.invoke(var36);
                                                var14[var15++] = (Integer)mBoxMaxX.invoke(var36);
                                                var14[var15++] = (Integer)mBoxMaxY.invoke(var36);
                                                var14[var15++] = (Integer)mBoxMaxZ.invoke(var36);
                                                var14[var15++] = adjOrdinal(var21);
                                                var14[var15++] = var37;
                                                var16++;
                                                if (var38 instanceof List var61) {
                                                   int var62 = var1 * 16;
                                                   int var41 = var2 * 16;

                                                   for (Object var43 : var61) {
                                                      int var44 = (Integer)mJGetSX.invoke(var43);
                                                      int var45 = (Integer)mJGetSZ.invoke(var43);
                                                      if (var44 > var62 - 12 && var45 > var41 - 12 && var44 < var62 + 15 + 12 && var45 < var41 + 15 + 12) {
                                                         if (var15 + 3 > var14.length) {
                                                            var14 = Arrays.copyOf(var14, var14.length * 2);
                                                            BEARD_BUF.set(var14);
                                                         }

                                                         var14[var15++] = var44;
                                                         var14[var15++] = (Integer)mJGetGY.invoke(var43);
                                                         var14[var15++] = var45;
                                                         var17++;
                                                      }
                                                   }
                                                }
                                             }
                                          }
                                       }
                                    }
                                 }
                              }
                           }
                        }
                     }

                     if (var16 == 0 && var17 == 0) {
                        return EMPTY_BEARD;
                     } else {
                        int[] var60 = new int[var15];
                        var60[0] = var16;
                        var60[1] = var17;
                        System.arraycopy(var14, 2, var60, 2, var15 - 2);
                        GenStats.BEARD_PIECES.addAndGet(var16);
                        GenStats.BEARD_CHUNKS.incrementAndGet();
                        return var60;
                     }
                  } else {
                     return EMPTY_BEARD;
                  }
               } else {
                  return EMPTY_BEARD;
               }
            }
         } catch (Throwable var46) {
            int var5 = BEARD_FAILURES.incrementAndGet();
            if (var5 >= 8) {
               beardBroken = true;
            }

            StackTraceElement[] var6 = var46.getStackTrace();
            StringBuilder var7 = new StringBuilder();

            for (int var8 = 0; var8 < 3 && var8 < var6.length; var8++) {
               var7.append(" | at ").append(var6[var8]);
            }

            LOG.warning("beard collection failed " + var5 + "/8" + (beardBroken ? ", disabling" : ", tolerated") + ": " + var46 + var7);
            return EMPTY_BEARD;
         }
      }
   }

   private static int adjOrdinal(Object var0) {
      return var0 instanceof Enum var1 ? var1.ordinal() : 0;
   }

   private static void initBridge(Object var0) {
      synchronized (BRIDGE_LOCK) {
         if (!bridgeReady && !bridgeBroken) {
            try {
               weakChunkField = findField(var0.getClass(), "weakChunk");
               weakChunkField.setAccessible(true);
               Class var2 = Class.forName("net.minecraft.core.BlockPos");
               Class var3 = Class.forName("net.minecraft.world.level.chunk.ProtoChunk");

               try {
                  markMethod = var3.getMethod("markPosForPostProcessing", var2);
               } catch (NoSuchMethodException var6) {
                  markMethod = var3.getMethod("markPosForPostprocessing", var2);
               }

               markMethod.setAccessible(true);
               blockPosCtor = var2.getConstructor(int.class, int.class, int.class);
               bridgeReady = true;
               LOG.info("NMS fluid-update marking bridge ready");
            } catch (Throwable var7) {
               bridgeBroken = true;
               LOG.warning("NMS marking bridge unavailable (no fluid postprocessing): " + var7);
            }
         }
      }
   }

   private static Field findField(Class<?> var0, String var1) throws NoSuchFieldException {
      for (Class var2 = var0; var2 != null; var2 = var2.getSuperclass()) {
         try {
            return var2.getDeclaredField(var1);
         } catch (NoSuchFieldException var4) {
         }
      }

      throw new NoSuchFieldException(var1);
   }

   private static void markFluidUpdates(ChunkData var0, long[] var1, int var2) {
      if (!bridgeBroken && var2 > 0) {
         if (!bridgeReady) {
            initBridge(var0);
            if (bridgeBroken || !bridgeReady) {
               return;
            }
         }

         try {
            if (!(weakChunkField.get(var0) instanceof WeakReference var4)) {
               GenStats.BRIDGE_NO_CHUNK.incrementAndGet();
               return;
            }

            Object var5 = var4.get();
            if (var5 == null) {
               GenStats.BRIDGE_NO_CHUNK.incrementAndGet();
               return;
            }

            GenStats.MARKS_SEEN.addAndGet(var2);

            for (int var6 = 0; var6 < var2; var6++) {
               long var7 = var1[var6];
               int var9 = (int)(var7 >> 38);
               int var10 = (int)(var7 << 26 >> 38);
               int var11 = (int)(var7 << 52 >> 52);
               Object var12 = blockPosCtor.newInstance(var9, var11, var10);
               markMethod.invoke(var5, var12);
            }

            GenStats.MARKS_LANDED.addAndGet(var2);
         } catch (Throwable var13) {
            GenStats.BRIDGE_ERROR.incrementAndGet();
            bridgeBroken = true;
            LOG.warning("fluid-update marking failed, disabling bridge: " + var13);
         }
      }
   }

   private static void setupDeco(CrusstyChunkGenerator.CtxPool var0, World var1) {
      if ("1".equals(System.getenv("CRUS_NATIVE_DECO"))) {
         try {
            long var2 = var0.firstCtx();
            String[] var4 = ChunkGenNative.decoStates(var2);
            String[][] var5 = ChunkGenNative.decoPlan(var2);
            if (var4 == null || var5 == null) {
               Logger.getLogger("CrusstyGen")
                  .warning(
                     "native deco: ctx has no deco engine (states="
                        + (var4 == null ? "null" : "ok")
                        + " plan="
                        + (var5 == null ? "null" : "ok")
                        + ") — vanilla decorations stay"
                  );
               return;
            }

            HashMap<String, Set<String>> var6 = new HashMap<>();
            CrusstyChunkGenerator.PackData var7 = packDataFor(var1.getName());
            if (var7 != null) {
               for (int var8 = 0; var8 < var7.paths().length; var8++) {
                  String var9 = var7.paths()[var8];
                  int var10 = var9.indexOf("/worldgen/biome/");
                  if (var10 >= 0 && var9.endsWith(".json")) {
                     String var11 = var9.substring(0, var10) + ":" + var9.substring(var10 + "/worldgen/biome/".length(), var9.length() - 5);
                     var6.put(var11, parseBiomeFeatureRefs(var7.blobs()[var8]));
                  }
               }
            }

            String[] var19 = new String[var6.size()];
            String[] var20 = new String[var6.size()];
            int var21 = 0;

            for (Map.Entry<String, Set<String>> var12 : var6.entrySet()) {
               var19[var21] = var12.getKey();
               var20[var21] = String.join("\u0001", (Iterable<? extends CharSequence>)var12.getValue());
               var21++;
            }

            if (!var6.isEmpty()) {
               ChunkGenNative.decoBiomeFeaturesFull(var2, var19, var20);
            }

            String[] var23 = ChunkGenNative.ctxBiomeNames(var2);
            HashSet var24 = var23 == null ? null : new HashSet<>(Arrays.asList(var23));
            Object var13 = null;

            try {
               Object var14 = Class.forName("org.bukkit.craftbukkit.CraftWorld").getMethod("getHandle").invoke(var1);
               Object var15 = var14.getClass().getMethod("getChunkSource").invoke(var14);
               var13 = var15.getClass().getMethod("getGenerator").invoke(var15);
            } catch (Throwable var16) {
               Logger.getLogger("CrusstyGen").warning("native deco: NMS generator unavailable (hybrid delegate off): " + var16);
            }

            if (DECO_SHARED_POOL) {
               Logger.getLogger("CrusstyGen").warning("deco ctx pool: shared fill pool (CRUS_DECO_SHARED_POOL=1, pre-Q5)");
               DECO_POOL = var0;
            } else {
               DECO_POOL = dedicatedDecoPool(var0, var4, var5);
            }

            Class var25 = Class.forName("com.planeta.crussty.DecoDriver");
            var25.getMethod("setup", World.class, String[].class, String[][].class, Map.class, Set.class, Object.class)
               .invoke(null, var1, var4, var5, var6, var24, var13);
            NATIVE_DECO = true;
            Logger.getLogger("CrusstyGen")
               .warning(
                  "native deco engine active ("
                     + var5.length
                     + " steps, "
                     + var4.length
                     + " states, "
                     + var24.size()
                     + " possible biomes) — vanilla decorations off"
               );
         } catch (ClassNotFoundException var17) {
            Logger.getLogger("CrusstyGen").warning("native deco: DecoDriver absent (vanilla decorations stay)");
         } catch (Throwable var18) {
            Throwable var3 = var18;

            while (var3.getCause() != null && var3.getCause() != var3) {
               var3 = var3.getCause();
            }

            Logger.getLogger("CrusstyGen").warning("native deco setup failed; vanilla decorations stay: " + var3);
         }
      }
   }

   private static CrusstyChunkGenerator.CtxPool dedicatedDecoPool(CrusstyChunkGenerator.CtxPool var0, String[] var1, String[][] var2) {
      try {
         // cont-190: lane count is env-tunable (CRUS_DECO_LANES, default 2 — the
         // cont-177 throughput-bound verdict). The deco wall = lanes x stretched
         // call wall; with the save-path CPU off the window (SAVE=1) the 2-core
         // box has headroom for a 3rd/4th lane — each extra ctx amortizes the
         // ~4ms/call scheduler stretch of the 0.33ms native core. Oversubscription
         // guard: lanes beyond 4 starve the fill/light workers (8 worker threads).
         int lanes = 2;
         try {
            lanes = Math.max(2, Math.min(4, Integer.parseInt(System.getenv("CRUS_DECO_LANES").trim())));
         } catch (Throwable varL) {
            // default 2
         }
         // cont-207 A12-cut: pool = lanes + CRUS_DECO_POOL_EXTRA. **VERDICT
         // cont-207: NEGATIVE — default 0.** Measured (honest window, DL=4):
         // extra=2 → acq 3370→460ms (mechanism works) BUT wall 4.073→4.754s
         // (+0.68s): the 1:1 ctx-lane mapping was a THROTTLE, not idle loss —
         // free ctxs let 4 lanes run truly concurrent (maxconc 3→4), the 2-core
         // box oversubscribes, every native batch stretches (p50 8.2→10.9ms,
         // max 100→207ms) and the per-hop cold chunk_ov/snap caches add CPU
         // (Workers 5.19→5.53 CPU-s). cont-177's throughput-bound verdict
         // reconfirmed: deco concurrency beyond ~3 on 2 cores is a net loss.
         // Kill-switch default 0 = the exact lanes-sized pool.
         int extra = 0;
         try {
            extra = Integer.parseInt(System.getenv("CRUS_DECO_POOL_EXTRA").trim());
         } catch (Throwable varE) {
            // default 2
         }
         if (extra < 0) {
            extra = 0;
         }
         CrusstyChunkGenerator.CtxPool var3 = var0.decoPool(lanes + extra);
         long var4 = var3.firstCtx();
         String[] var6 = ChunkGenNative.decoStates(var4);
         String[][] var7 = ChunkGenNative.decoPlan(var4);
         if (var6 != null && var7 != null && Arrays.deepEquals(var6, var1) && Arrays.deepEquals(var7, var2)) {
            Logger.getLogger("CrusstyGen")
               .warning(
                  "deco ctx pool: dedicated pool active (" + (lanes + extra) + " ctxs for " + lanes + " lanes, deco tables verified against the fill pool) — CRUS_DECO_SHARED_POOL=1 restores the shared pool"
               );
            return var3;
         } else {
            Logger.getLogger("CrusstyGen")
               .warning("deco ctx pool: dedicated ctx deco tables diverge from the fill pool — sharing the fill pool (CRUS_DECO_SHARED_POOL behavior)");
            return var0;
         }
      } catch (Throwable var8) {
         Logger.getLogger("CrusstyGen").warning("deco ctx pool: dedicated pool creation failed (" + var8 + ") — sharing the fill pool");
         return var0;
      }
   }

   private static void setupOre(CrusstyChunkGenerator.CtxPool var0, World var1) {
      if ("1".equals(System.getenv("CRUS_NATIVE_ORE"))) {
         try {
            long var2 = var0.firstCtx();
            String[] var4 = ChunkGenNative.decoStates(var2);
            if (var4 == null) {
               Logger.getLogger("CrusstyGen").warning("native ore: ctx has no deco registry (states=null) — vanilla ores stay");
               return;
            }

            String[][] var5 = ChunkGenNative.decoPlan(var2);
            if (DECO_SHARED_POOL) {
               Logger.getLogger("CrusstyGen").warning("deco ctx pool: shared fill pool (CRUS_DECO_SHARED_POOL=1, pre-Q5)");
               DECO_POOL = var0;
            } else {
               DECO_POOL = dedicatedDecoPool(var0, var4, var5);
            }

            Class.forName("com.planeta.crussty.OreHook").getMethod("setup", World.class, String[].class, String[][].class).invoke(null, var1, var4, var5);
         } catch (Throwable var6) {
            Logger.getLogger("CrusstyGen").warning("native ore setup failed (vanilla ores stay): " + var6);
         }
      }
   }

   private static Set<String> parseBiomeFeatureRefs(byte[] var0) {
      HashSet var1 = new HashSet();
      if (var0 == null) {
         return var1;
      } else {
         String var2 = new String(var0, StandardCharsets.UTF_8);
         int var3 = var2.indexOf("\"features\"");
         if (var3 < 0) {
            return var1;
         } else {
            int var4 = var2.indexOf(91, var3);
            if (var4 < 0) {
               return var1;
            } else {
               int var5 = 0;

               for (int var6 = var4; var6 < var2.length(); var6++) {
                  char var7 = var2.charAt(var6);
                  if (var7 == '"') {
                     int var8 = var2.indexOf(34, var6 + 1);

                     while (var8 > 0 && var2.charAt(var8 - 1) == '\\') {
                        var8 = var2.indexOf(34, var8 + 1);
                     }

                     if (var8 < 0) {
                        break;
                     }

                     if (var5 > 0) {
                        var1.add(var2.substring(var6 + 1, var8));
                     }

                     var6 = var8;
                  } else if (var7 == '[' || var7 == '{') {
                     var5++;
                  } else if (var7 == ']' || var7 == '}') {
                     if (--var5 <= 0) {
                        break;
                     }
                  }
               }

               return var1;
            }
         }
      }
   }

   private static void setupSurface(CrusstyChunkGenerator.CtxPool var0, World var1) {
      synchronized (SURFACE_RETRY_LOCK) {
         if (!NATIVE_SURFACE) {
            if (!var0.hasPacks && !"1".equals(System.getenv("CRUS_FORCE_NATIVE_SURFACE"))) {
               Logger.getLogger("CrusstyGen")
                  .info("native surface: vanilla world — Java surface stays (measured winner on 26.3; CRUS_FORCE_NATIVE_SURFACE=1 overrides)");
            } else {
               applySurfaceHandshake(var0, var1);
            }
         }
      }
   }

   private static void applySurfaceHandshake(CrusstyChunkGenerator.CtxPool var0, World var1) {
      if ("1".equals(System.getenv("CRUS_NO_NATIVE_SURFACE"))) {
         Logger.getLogger("CrusstyGen").info("native surface DISABLED via CRUS_NO_NATIVE_SURFACE");
      } else if (!TAKEOVER_NOISE && !"1".equals(System.getenv("CRUS_FORCE_NATIVE_SURFACE"))) {
         // cont-186 parity guard: without the fill takeover the in-window noise
         // is the VANILLA Java fill, so the vanilla surface stage must run on
         // top of it. Arming surface263 here would skip the vanilla surface
         // and strip terrain of surface blocks. The handshake only arms with
         // the takeover (or the explicit override).
         Logger.getLogger("CrusstyGen")
            .info("native surface handshake deferred (takeover off — vanilla noise+surface parity state)");
      } else {
         try {
            long var2 = var0.firstCtx();
            String[] var4 = ChunkGenNative.surfaceStates(var2);
            if (var4 == null || var4.length == 0) {
               return;
            }

            if (!bulkReady && !bulkBroken) {
               initBulk();
            }

            LOG.info("surface handshake: bulkReady=" + bulkReady + " bulkBroken=" + bulkBroken + " reason=" + bulkFailReason);
            Class var5 = Class.forName("com.planeta.crussty.SurfaceSetup");
            var5.getMethod("apply", long[].class, World.class, String[].class, String.class)
               .invoke(null, var0.all(), var1, var4, var1.getName());
            NATIVE_SURFACE = true;
            Logger.getLogger("CrusstyGen").info("native surface engine active (" + var4.length + " states)");
         } catch (ClassNotFoundException var6) {
            Logger.getLogger("CrusstyGen").info("native surface: mojmap companion absent (vanilla surface stays)");
         } catch (Throwable var7) {
            Throwable var3 = var7;

            while (var3.getCause() != null && var3.getCause() != var3) {
               var3 = var3.getCause();
            }

            Logger.getLogger("CrusstyGen").warning("native surface setup failed; vanilla surface stays: " + var3);
         }
      }
   }

   private static void retrySurface(CrusstyChunkGenerator.CtxPool var0, WorldInfo var1) {
      // cont-186: bounded retry instead of one-shot. The noise1 leg lost the
      // handshake permanently when the first fill raced the boot (one-shot
      // surfaceRetried=true). 3 attempts with a 1s pause; concurrent workers
      // funnel through SURFACE_RETRY_LOCK and stop as soon as NATIVE_SURFACE
      // flips.
      if (!NATIVE_SURFACE) {
         synchronized (SURFACE_RETRY_LOCK) {
            for (int attempt = 0; attempt < 3 && !NATIVE_SURFACE && !surfaceRetriedRetryDone(); attempt++) {
               if (attempt > 0) {
                  try {
                     Thread.sleep(1000L);
                  } catch (InterruptedException var9) {
                     Thread.currentThread().interrupt();
                     break;
                  }
               }

               try {
                  if (!bulkReady && !bulkBroken) {
                     initBulk();
                  }

                  if (!bulkReady) {
                     Logger.getLogger("CrusstyGen").warning("surface retry skipped: bulk init unavailable (reason=" + bulkFailReason + ")");
                     return;
                  }

                  World var2 = Bukkit.getWorld(var1.getName());
                  if (var2 == null) {
                     return;
                  }

                  applySurfaceHandshake(var0, var2);
                  Logger.getLogger("CrusstyGen").info("surface handshake retry[" + attempt + "] -> NATIVE_SURFACE=" + NATIVE_SURFACE);
               } catch (Throwable var3) {
                  Logger.getLogger("CrusstyGen").warning("surface retry failed (vanilla surface stays): " + var3);
               }
            }

            surfaceRetried = true;
         }
      }
   }

   private static boolean surfaceRetriedRetryDone() {
      return surfaceRetried;
   }

   static synchronized short[] extendPalette(String[] var0, Function<String, Object> var1) {
      if (sectionStatesById == null && !initBulk()) {
         Logger.getLogger("CrusstyGen").warning("native surface: bulk init failed: " + bulkFailReason);
         return null;
      } else {
         Object[] var2 = sectionStatesById;
         if (var2 != null && matAir != null && globalIdById != null && palIdxScratch != null) {
            int var3 = var2.length - var0.length;
            if (var3 > 0) {
               boolean var4 = true;

               try {
                  for (int var5 = 0; var5 < var0.length && var4; var5++) {
                     if (var2[var3 + var5] != var1.apply(var0[var5])) {
                        var4 = false;
                     }
                  }
               } catch (Throwable var32) {
                  var4 = false;
               }

               if (var4) {
                  short[] var35 = new short[var0.length];

                  for (int var36 = 0; var36 < var0.length; var36++) {
                     var35[var36] = (short)(var3 + var36);
                  }

                  Logger.getLogger("CrusstyGen").info("extendPalette: surface states already present (ids " + var3 + ".." + (var3 + var0.length - 1) + ")");
                  return var35;
               }
            }

            int var33 = var2.length;
            int var34 = var33 + var0.length;
            Object[] var6 = Arrays.copyOf(var2, var34);
            BlockData[] var7 = bdataById == null ? new BlockData[var34] : Arrays.copyOf(bdataById, var34);
            boolean[] var8 = Arrays.copyOf(matAir, var34);
            boolean[] var9 = Arrays.copyOf(matTicking, var34);
            boolean[] var10 = Arrays.copyOf(matFluidTicking, var34);
            boolean[] var11 = Arrays.copyOf(matSpecial, var34);
            int[] var12 = Arrays.copyOf(globalIdById, var34);
            int[] var13 = Arrays.copyOf(palIdxScratch, var34);

            try {
               Class var14 = Class.forName("net.minecraft.world.level.block.state.BlockState");
               Method var15 = var14.getMethod("isAir");
               Method var16 = var14.getMethod("isRandomlyTicking");
               Method var17 = var14.getMethod("getFluidState");

               Class var18;
               try {
                  var18 = Class.forName("org.bukkit.craftbukkit.block.data.CraftBlockData");
               } catch (ClassNotFoundException var30) {
                  var18 = Class.forName("org.bukkit.craftbukkit.block.CraftBlockData");
               }

               Method var19;
               try {
                  var19 = var18.getMethod("fromData", var14);
               } catch (NoSuchMethodException var29) {
                  var19 = var18.getMethod("createData", var14);
               }

               Class var20 = Class.forName("net.minecraft.world.level.material.FluidState");
               Method var21 = var20.getMethod("isRandomlyTicking");
               Method var22 = var20.getMethod("isEmpty");
               Object var23 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);
               Method var24 = var23.getClass().getMethod("getId", Object.class);

               for (int var25 = 0; var25 < var0.length; var25++) {
                  Object var26 = var1.apply(var0[var25]);
                  int var27 = var33 + var25;
                  var6[var27] = var26;
                  var7[var27] = (BlockData)var19.invoke(null, var26);
                  var8[var27] = (Boolean)var15.invoke(var26);
                  var9[var27] = (Boolean)var16.invoke(var26);
                  Object var28 = var17.invoke(var26);
                  var10[var27] = (Boolean)var21.invoke(var28) && !(Boolean)var22.invoke(var28);
                  var11[var27] = (Boolean)mSpecialPred.invoke(null, var26);
                  var12[var27] = (Integer)var24.invoke(var23, var26);
               }
            } catch (Throwable var31) {
               Logger.getLogger("CrusstyGen").warning("native surface: state resolve failed: " + var31);
               return null;
            }

            sectionStatesById = var6;
            bdataById = var7;
            matAir = var8;
            matTicking = var9;
            matFluidTicking = var10;
            matSpecial = var11;
            globalIdById = var12;
            // cont-170 hygiene: the cached opaque masks are sized by the OLD
            // id space — rebuildHeightmaps indexed them by id and threw
            // AIOOBE once extendPalette grew the tables mid-session, which
            // made bulkBroken permanent (layoutV1 for the rest of the run).
            opaqueCache.clear();
            palIdxScratch = var13;
            short[] var37 = new short[var0.length];

            for (int var38 = 0; var38 < var0.length; var38++) {
               var37[var38] = (short)(var33 + var38);
            }

            return var37;
         } else {
            LOG.warning(
               "extendPalette: palette globals null (states="
                  + (var2 != null)
                  + " matAir="
                  + (matAir != null)
                  + " gid="
                  + (globalIdById != null)
                  + " pis="
                  + (palIdxScratch != null)
                  + " bulkReady="
                  + bulkReady
                  + " bulkBroken="
                  + bulkBroken
                  + " reason="
                  + bulkFailReason
                  + ")"
            );
            return null;
         }
      }
   }

   static {
      boolean var0 = false;

      try {
         var0 = "1".equals(System.getenv("CRUS_NATIVE_CARVERS"));
      } catch (Throwable var4) {
      }

      NATIVE_CARVERS = var0;
      var0 = false;

      try {
         var0 = "1".equals(System.getenv("CRUS_CARVE_IN_FILL"));
      } catch (Throwable var3) {
      }

      CARVE_IN_FILL = var0;
      NATIVE_DECO = false;
      int var0i = 121;

      try {
         String var1 = System.getenv("CRUS_PACK_FORMAT");
         if (var1 != null) {
            var0i = Integer.parseInt(var1.trim());
         }
      } catch (Throwable var2) {
      }

      PACK_FORMAT = var0i;
      FILL_MARGIN_LIGHT = fillMarginLight();
      DIRECT_BATCH = directEnv("CRUS_DIRECT_BATCH", 6);
      BULK_LOCK = new Object();
      HGET_REPAIR = new ConcurrentHashMap<>();
      HGET_REPAIR_FAILED = Collections.newSetFromMap(new ConcurrentHashMap<>());
      UNSAFE = locateUnsafe();
      TEST_BREAK_UNREFLECT = "1".equals(System.getenv("CRUS_TEST_BREAK_UNREFLECT"));
      opaqueCache = new ConcurrentHashMap<>();
      bulkFailReason = "not-initialized";
      swapFail = null;
      swapProbed = false;
      valuesScratch = new Object[17];
      CHUNKS_SEEN = new AtomicLong();
      BEARD_LOCK = new Object();
      BEARD_FAILURES = new AtomicInteger();
      BEARD_BUF = ThreadLocal.withInitial(() -> new int[256]);
      BEARD_EMPTY = new int[1];
      BEARD_ENABLED = System.getenv("CRUS_NO_BEARD") == null;
      EMPTY_BEARD = new int[]{0, 0};
      BRIDGE_LOCK = new Object();
      LOG = Logger.getLogger("CrusstyGen");
   }

   private static final class CachedFill {
      final short[] out;
      final long[] marks;
      final int nMarks;
      // cont-203 A9: the prebuilt section objects (palette data + tick lists
      // + counters + packed hmap words) — built by the direct driver at
      // prewarm; the serve attaches them (hSet only) instead of running the
      // per-section ctors and the per-index ticking adds.
      volatile Prebuilt pb;

      CachedFill(short[] var1, long[] var2, int var3) {
         this.out = var1;
         this.marks = var2;
         this.nMarks = var3;
      }
   }

   // cont-203 A9 prebuilt-sections cache payload (one per cached fill).
   private static final class Prebuilt {
      final byte[] mode = new byte[24]; // 0 air, 2 linear, 3 global, 4 broken
      final Object[] palData = new Object[24];
      final Object[] tickList = new Object[24];
      final short[] nonEmpty = new short[24];
      final short[] tickCnt = new short[24];
      final short[] fluidCnt = new short[24];
      final short[] specCnt = new short[24];
      final long[] hmapWords;
      final Object[] hmapTypes;
      final int nHmap;

      Prebuilt(long[] hw, Object[] ht, int nh) {
         this.hmapWords = hw;
         this.hmapTypes = ht;
         this.nHmap = nh;
      }
   }

   private static volatile boolean PREBUILT_DBG;
   private static final boolean PREBUILT_VERIFY =
      "1".equals(System.getenv("CRUS_PREBUILT_VERIFY"));
   private static final boolean PREBUILT_ON =
      !"0".equals(System.getenv("CRUS_PREBUILT"));

   interface CrusstyFiller {
      int fill(long var1, int var3, int var4, int[] var5);
   }

   private static final class CtxPool {
      private final long[] ctxs;
      private final ReentrantLock[] locks;
      private final AtomicInteger rr = new AtomicInteger();
      final boolean hasPacks;
      private final long seed;
      private final int minY;
      private final int height;
      private final int sea;
      private final CrusstyChunkGenerator.PackData packs;
      private CrusstyChunkGenerator.CtxPool decoPool;
      final long heightsCtx;
      final ReentrantLock heightsLock = new ReentrantLock();

      long[] all() {
         return (long[])this.ctxs.clone();
      }

      CtxPool(int var1, long var2, int var4, int var5, int var6, CrusstyChunkGenerator.PackData var7) {
         this(var1, var2, var4, var5, var6, var7, true);
      }

      CtxPool(int var1, long var2, int var4, int var5, int var6, CrusstyChunkGenerator.PackData var7, boolean var8) {
         this.seed = var2;
         this.minY = var4;
         this.height = var5;
         this.sea = var6;
         this.packs = var7;
         this.hasPacks = var7 != null;
         this.ctxs = new long[var1];
         this.locks = new ReentrantLock[var1];

         for (int var9 = 0; var9 < var1; var9++) {
            long var10;
            if (var7 != null) {
               var10 = ChunkGenNative.newCtxAssets(var2, var6, var7.paths(), var7.blobs());
               if (var10 == 0L) {
                  Logger.getLogger("CrusstyGen")
                     .warning("native datapack worldgen failed to parse; using embedded vanilla (CHIMERA MODE - terrain will NOT match the packs)");
               }
            } else {
               var10 = 0L;
            }

            if (var10 == 0L) {
               var10 = ChunkGenNative.newCtx(var2, var4, var5, var6);
            }

            if (var10 == 0L) {
               for (int var19 = 0; var19 < var9; var19++) {
                  ChunkGenNative.freeCtx(this.ctxs[var19]);
               }

               throw new IllegalStateException("crussty_chunkgen ctx_new failed for seed " + var2 + " sea " + var6);
            }

            this.ctxs[var9] = var10;
            this.locks[var9] = new ReentrantLock();
            synchronized (CrusstyChunkGenerator.CTX) {
               CrusstyChunkGenerator.CTX.add(var10);
            }
         }

         if (var8) {
            long var17;
            if (var7 != null) {
               var17 = ChunkGenNative.newCtxAssets(var2, var6, var7.paths(), var7.blobs());
            } else {
               var17 = 0L;
            }

            if (var17 == 0L) {
               var17 = ChunkGenNative.newCtx(var2, var4, var5, var6);
            }

            if (var17 == 0L) {
               for (int var18 = 0; var18 < var1; var18++) {
                  ChunkGenNative.freeCtx(this.ctxs[var18]);
               }

               throw new IllegalStateException("crussty_chunkgen heights ctx_new failed for seed " + var2);
            }

            this.heightsCtx = var17;
            synchronized (CrusstyChunkGenerator.CTX) {
               CrusstyChunkGenerator.CTX.add(var17);
            }
         } else {
            this.heightsCtx = 0L;
         }
      }

      synchronized CrusstyChunkGenerator.CtxPool decoPool(int var1) {
         if (this.decoPool == null) {
            this.decoPool = new CrusstyChunkGenerator.CtxPool(var1, this.seed, this.minY, this.height, this.sea, this.packs, false);
         }

         return this.decoPool;
      }

      long firstCtx() {
         return this.ctxs[0];
      }

      long[] allWithHeights() {
         long[] var1 = new long[this.ctxs.length + 1];
         System.arraycopy(this.ctxs, 0, var1, 0, this.ctxs.length);
         var1[this.ctxs.length] = this.heightsCtx;
         return var1;
      }

      long acquire(ReentrantLock[] var1) {
         int var2 = this.ctxs.length;
         int var3 = Math.floorMod(this.rr.getAndIncrement(), var2);

         for (int var4 = 0; var4 < var2; var4++) {
            int var5 = (var3 + var4) % var2;
            if (this.locks[var5].tryLock()) {
               var1[0] = this.locks[var5];
               return this.ctxs[var5];
            }
         }

         int var6 = var3 % var2;
         this.locks[var6].lock();
         var1[0] = this.locks[var6];
         return this.ctxs[var6];
      }

      void freeAll() {
         for (long var4 : this.ctxs) {
            ChunkGenNative.freeCtx(var4);
         }

         if (this.heightsCtx != 0L) {
            ChunkGenNative.freeCtx(this.heightsCtx);
         }

         if (this.decoPool != null) {
            this.decoPool.freeAll();
            this.decoPool = null;
         }
      }
   }

   private static final class JsonScanner {
      private final String s;

      JsonScanner(String var1) {
         this.s = var1;
      }

      int len() {
         return this.s.length();
      }

      char charAt(int var1) {
         return this.s.charAt(var1);
      }

      String slice(int var1, int var2) {
         return this.s.substring(var1, Math.min(var2, this.s.length()));
      }

      int indexOfNonWs(int var1) {
         int var2 = Math.max(0, var1);

         while (var2 < this.s.length() && Character.isWhitespace(this.s.charAt(var2))) {
            var2++;
         }

         return var2 < this.s.length() ? var2 : -1;
      }

      int findKey(String var1) {
         return this.findKeyFrom(var1, 0);
      }

      int findKeyFrom(String var1, int var2) {
         String var3 = "\"" + var1 + "\"";

         for (int var4 = this.s.indexOf(var3, Math.max(0, var2)); var4 >= 0; var4 = this.s.indexOf(var3, var4 + 1)) {
            int var5 = this.indexOfNonWs(var4 + var3.length());
            if (var5 >= 0 && this.s.charAt(var5) == ':') {
               return var4;
            }
         }

         return -1;
      }

      int findStringEnd(int var1) {
         for (int var2 = var1 + 1; var2 < this.s.length(); var2++) {
            char var3 = this.s.charAt(var2);
            if (var3 == '\\') {
               var2++;
            } else if (var3 == '"') {
               return var2 + 1;
            }
         }

         return -1;
      }
   }

   private record PackData(String[] paths, byte[][] blobs, int hash) {
   }

   private record WorldKey(long seed, int seaLevel, int packHash) {
   }
}
