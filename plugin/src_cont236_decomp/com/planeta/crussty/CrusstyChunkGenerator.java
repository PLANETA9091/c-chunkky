/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.Bukkit
 *  org.bukkit.HeightMap
 *  org.bukkit.Material
 *  org.bukkit.World
 *  org.bukkit.block.data.BlockData
 *  org.bukkit.generator.BlockPopulator
 *  org.bukkit.generator.ChunkGenerator
 *  org.bukkit.generator.ChunkGenerator$ChunkData
 *  org.bukkit.generator.LimitedRegion
 *  org.bukkit.generator.WorldInfo
 */
package com.planeta.crussty;

import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.GenStats;
import java.io.File;
import java.io.IOException;
import java.lang.invoke.CallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;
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
import sun.misc.Unsafe;

public final class CrusstyChunkGenerator
extends ChunkGenerator {
    private static final Set<Long> CTX = ConcurrentHashMap.newKeySet();
    private static final Map<Long, ReentrantLock> LOCKS = new ConcurrentHashMap<Long, ReentrantLock>();
    private static final int ARRAY_SIZE = 98304;
    private static final int MARK_CAP = 65536;
    private final ThreadLocal<short[]> buf = ThreadLocal.withInitial(() -> new short[98304]);
    private static final ThreadLocal<long[]> MARK_BUF = ThreadLocal.withInitial(() -> new long[65536]);
    private static final boolean DIRECT_ENABLED = "1".equals(System.getenv("CRUS_DIRECT"));
    private static final int DIRECT_RING = CrusstyChunkGenerator.directEnv("CRUS_DIRECT_RING", 1);
    private static final int DIRECT_MAX = CrusstyChunkGenerator.directEnv("CRUS_DIRECT_MAX", 1280);
    private static final boolean PREWARM_ONLY = !"0".equals(System.getenv("CRUS_PREWARM_ONLY"));
    private static final int DIRECT_QUEUE_CAP = CrusstyChunkGenerator.directEnv("CRUS_DIRECT_QUEUE_CAP", 1024);
    private static final Map<String, CrusstyChunkGenerator> DIRECT_INSTANCES = new ConcurrentHashMap<String, CrusstyChunkGenerator>();
    static final AtomicLong DIRECT_HITS = new AtomicLong();
    static final AtomicLong DIRECT_LIVE = new AtomicLong();
    static final AtomicLong DIRECT_BATCH_FILLS = new AtomicLong();
    private final ConcurrentHashMap<Long, CachedFill> directCache = new ConcurrentHashMap();
    private final ConcurrentHashMap<Long, Boolean> directBusy = new ConcurrentHashMap();
    private final ConcurrentHashMap<Long, Boolean> directServed = new ConcurrentHashMap();
    private final ArrayDeque<Long> directOrder = new ArrayDeque();
    private final Object directOrderLock = new Object();
    private final ConcurrentLinkedQueue<long[]> directQueue = new ConcurrentLinkedQueue();
    private final AtomicInteger directQueued = new AtomicInteger();
    private volatile Thread directThread;
    private volatile boolean directFailed;
    private WorldInfo directWorldInfo;
    private CtxPool directPool;
    private static final Map<String, PackData> PACK_CACHE = new ConcurrentHashMap<String, PackData>();
    private static final boolean DP_NATIVE = !"0".equals(System.getenv("CRUS_DP_NATIVE"));
    private static final Map<WorldKey, CtxPool> POOLS = new ConcurrentHashMap<WorldKey, CtxPool>();
    private static final Map<String, Integer> SEA_CACHE = new ConcurrentHashMap<String, Integer>();
    private static final int POOL_SIZE = Math.max(2, CrusstyChunkGenerator.directEnv("CRUS_CTX_POOL", Runtime.getRuntime().availableProcessors()));
    private static final int DECO_POOL_SIZE = 2;
    private static final boolean DECO_SHARED_POOL = "1".equals(System.getenv("CRUS_DECO_SHARED_POOL"));
    private static volatile boolean NATIVE_SURFACE = false;
    private static final Object SURFACE_RETRY_LOCK = new Object();
    private static volatile boolean surfaceRetried;
    private static final boolean TAKEOVER_NOISE;
    private static final boolean BEARD_BLOCK;
    private static final boolean NATIVE_CARVERS;
    private static final boolean CARVE_IN_FILL;
    private static volatile boolean NATIVE_DECO;
    private static volatile CtxPool DECO_POOL;
    private final ConcurrentHashMap<Long, int[]> heightCache = new ConcurrentHashMap();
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
    private static MethodHandle mhTickingListSet;
    private static Constructor<?> tickListCtor;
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
    private static final boolean PACK_ON;
    private static final boolean PACK_HMAP;
    private static final ThreadLocal<PackScratch> PACK_SCRATCH;
    private static final AtomicLong HMAP_MISMATCH;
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
    private static final Map<String, Map<String, float[]>> PACK_BIOME_TEMPS;
    private static volatile boolean packSkipLogged;
    private static volatile long packSkipCount;
    private static volatile boolean PREBUILT_DBG;
    private static final boolean PREBUILT_VERIFY;
    private static final boolean PREBUILT_ON;

    private static int directEnv(String string, int n) {
        String string2 = System.getenv(string);
        if (string2 != null && !string2.isBlank()) {
            try {
                return Integer.parseInt(string2.trim());
            }
            catch (NumberFormatException numberFormatException) {
                return n;
            }
        }
        return n;
    }

    private static long directKey(int n, int n2) {
        return (long)n << 32 ^ (long)n2 & 0xFFFFFFFFL;
    }

    private static boolean beardHasPieces(int[] nArray) {
        return nArray.length >= 2 && (nArray[0] != 0 || nArray[1] != 0);
    }

    private void directMarkServed(int n, int n2) {
        if (this.directServed.size() > 4096) {
            this.directServed.clear();
        }
        this.directServed.put(CrusstyChunkGenerator.directKey(n, n2), Boolean.TRUE);
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private void directEvictFifo() {
        Long l;
        Object object = this.directOrderLock;
        synchronized (object) {
            l = this.directOrder.pollFirst();
        }
        if (l != null) {
            this.directCache.remove(l);
        }
    }

    public static boolean directWarmRect(String string, int n, int n2, int n3, long l) {
        if (!DIRECT_ENABLED) {
            return false;
        }
        CrusstyChunkGenerator crusstyChunkGenerator = DIRECT_INSTANCES.get(string);
        if (crusstyChunkGenerator != null && !crusstyChunkGenerator.directFailed && crusstyChunkGenerator.directWorldInfo != null && crusstyChunkGenerator.directPool != null) {
            int n4;
            int n5;
            crusstyChunkGenerator.ensureDirectDriver(crusstyChunkGenerator.directWorldInfo, crusstyChunkGenerator.directPool);
            int n6 = DIRECT_RING;
            block0: for (int i = -n6; i <= n3 + n6; ++i) {
                for (int j = -n6; j <= n3 + n6; ++j) {
                    n5 = n + j;
                    n4 = n2 + i;
                    Long l2 = CrusstyChunkGenerator.directKey(n5, n4);
                    if (crusstyChunkGenerator.directServed.containsKey(l2) || crusstyChunkGenerator.directCache.containsKey(l2) || crusstyChunkGenerator.directBusy.containsKey(l2)) continue;
                    if (crusstyChunkGenerator.directQueued.get() >= DIRECT_QUEUE_CAP) continue block0;
                    if (crusstyChunkGenerator.directCache.size() >= DIRECT_MAX) {
                        crusstyChunkGenerator.directEvictFifo();
                    }
                    crusstyChunkGenerator.directQueued.incrementAndGet();
                    crusstyChunkGenerator.directQueue.offer(new long[]{n5, n4});
                }
            }
            long l3 = System.nanoTime() + l * 1000000L;
            n5 = (n3 + 1) * (n3 + 1);
            while (System.nanoTime() < l3) {
                n4 = 0;
                for (int i = 0; i <= n3; ++i) {
                    for (int j = 0; j <= n3; ++j) {
                        if (!crusstyChunkGenerator.directCache.containsKey(CrusstyChunkGenerator.directKey(n + j, n2 + i))) continue;
                        ++n4;
                    }
                }
                if (n4 >= n5) {
                    return true;
                }
                LockSupport.parkNanos(2000000L);
            }
            return false;
        }
        return false;
    }

    public static String directPrewarmAsync(String string, int n, int n2, int n3, long l) {
        Thread thread = new Thread(() -> {
            try {
                boolean bl = CrusstyChunkGenerator.directWarmRect(string, n, n2, n3, l);
                LOG.info("[CrusstyGen] prewarm rect[" + n + ".." + (n + n3) + "," + (n2 + n3) + "] full=" + bl);
            }
            catch (Throwable throwable) {
                LOG.warning("[CrusstyGen] prewarm failed: " + String.valueOf(throwable));
            }
        }, "crussty-prewarm");
        thread.setDaemon(true);
        thread.start();
        return "prewarm started rect[" + n + ".." + (n + n3) + "," + n2 + ".." + (n2 + n3) + "]";
    }

    public static String directPrewarmStat(String string) {
        CrusstyChunkGenerator crusstyChunkGenerator = DIRECT_INSTANCES.get(string);
        return crusstyChunkGenerator == null ? "queued=0 busy=0 cache=0 served=0 hit=0 live=0 batchfills=0 world=absent" : "queued=" + crusstyChunkGenerator.directQueued.get() + " busy=" + crusstyChunkGenerator.directBusy.size() + " cache=" + crusstyChunkGenerator.directCache.size() + " served=" + crusstyChunkGenerator.directServed.size() + " hit=" + DIRECT_HITS.get() + " live=" + DIRECT_LIVE.get() + " batchfills=" + DIRECT_BATCH_FILLS.get();
    }

    public boolean shouldGenerateNoise() {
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

    public void generateCaves(WorldInfo worldInfo, Random random, int n, int n2, ChunkGenerator.ChunkData chunkData) {
        if (NATIVE_CARVERS && !CARVE_IN_FILL) {
            try {
                Object object = chunkData.getClass().getMethod("getHandle", new Class[0]).invoke((Object)chunkData, new Object[0]);
                Class.forName("com.planeta.crussty.CarverDriver").getMethod("carveNative", Class.forName("net.minecraft.world.level.chunk.ChunkAccess"), Integer.TYPE, Integer.TYPE).invoke(null, object, n, n2);
            }
            catch (Throwable throwable) {
                Logger.getLogger("CrusstyGen").warning("native carve (generateCaves) failed: " + String.valueOf(throwable));
            }
        }
    }

    static Object[] bulkStatesById() {
        CrusstyChunkGenerator.initBulk();
        return sectionStatesById;
    }

    public boolean shouldGenerateDecorations() {
        return !NATIVE_DECO;
    }

    static long decoAcquire(ReentrantLock[] reentrantLockArray) {
        CtxPool ctxPool = DECO_POOL;
        return ctxPool == null ? 0L : ctxPool.acquire(reentrantLockArray);
    }

    static boolean decoAnyFree() {
        ReentrantLock[] reentrantLockArray;
        CtxPool ctxPool = DECO_POOL;
        if (ctxPool == null) {
            return false;
        }
        for (ReentrantLock reentrantLock : reentrantLockArray = ctxPool.locks) {
            if (reentrantLock.isLocked()) continue;
            return true;
        }
        return false;
    }

    static void decoRelease(ReentrantLock[] reentrantLockArray) {
        if (reentrantLockArray[0] != null) {
            reentrantLockArray[0].unlock();
        }
    }

    public boolean shouldGenerateStructures() {
        return true;
    }

    public boolean shouldGenerateMobs() {
        return true;
    }

    public int getBaseHeight(WorldInfo worldInfo, Random random, int n, int n2, HeightMap heightMap) {
        int[] nArray;
        int n3;
        int n4;
        if (heightMap != HeightMap.WORLD_SURFACE_WG && heightMap != HeightMap.WORLD_SURFACE) {
            if (heightMap != HeightMap.OCEAN_FLOOR_WG && heightMap != HeightMap.OCEAN_FLOOR) {
                return super.getBaseHeight(worldInfo, random, n, n2, heightMap);
            }
            n4 = 256;
        } else {
            n4 = 0;
        }
        int n5 = n >> 4;
        int n6 = n2 >> 4;
        long l2 = (long)n5 << 32 | (long)n6 & 0xFFFFFFFFL;
        if (this.heightCache.size() > 65536) {
            this.heightCache.clear();
        }
        return (n3 = (nArray = this.heightCache.computeIfAbsent(l2, l -> this.computeColumnHeights(worldInfo, n5, n6)))[n4 + ((n2 & 0xF) << 4 | n & 0xF)]) < 0 ? worldInfo.getMinHeight() : worldInfo.getMinHeight() + n3 + 1;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private int[] computeColumnHeights(WorldInfo worldInfo, int n, int n2) {
        long l = worldInfo.getSeed();
        int n3 = worldInfo.getMinHeight();
        int n4 = worldInfo.getMaxHeight() - worldInfo.getMinHeight();
        CtxPool ctxPool = CrusstyChunkGenerator.poolFor(worldInfo, l, n3, n4);
        short[] sArray = this.buf.get();
        ctxPool.heightsLock.lock();
        try {
            ChunkGenNative.fill(ctxPool.heightsCtx, n, n2, sArray);
        }
        finally {
            ctxPool.heightsLock.unlock();
        }
        int[] nArray = new int[512];
        Arrays.fill(nArray, -1);
        Material[] materialArray = GenStats.MATERIALS;
        block3: for (int i = 0; i < 256; ++i) {
            for (int j = n4 - 1; j >= 0; --j) {
                Material material;
                short s = sArray[(j << 8) + i];
                if (s == 0) continue;
                nArray[i] = j;
                Material material2 = material = s < materialArray.length ? materialArray[s] : null;
                if (material == null || !material.isSolid()) continue;
                nArray[256 + i] = j;
                continue block3;
            }
        }
        return nArray;
    }

    static CtxPool poolFor(WorldInfo worldInfo, long l, int n, int n2) {
        return CrusstyChunkGenerator.poolForNamed(worldInfo.getName(), l, n, n2);
    }

    static CtxPool poolForNamed(String string, long l, int n, int n2) {
        int n3 = CrusstyChunkGenerator.resolveSeaLevel(string);
        PackData packData = CrusstyChunkGenerator.packDataFor(string);
        WorldKey worldKey2 = new WorldKey(l, n3, packData == null ? 0 : packData.hash());
        return POOLS.computeIfAbsent(worldKey2, worldKey -> {
            Logger.getLogger("CrusstyGen").info("ctx pool: seed=" + l + " sea=" + n3 + " packs=" + (String)(packData == null ? "none (embedded vanilla)" : packData.paths().length + " assets hash=" + packData.hash()));
            return new CtxPool(POOL_SIZE, l, n, n2, n3, packData);
        });
    }

    static long firstCtx(CtxPool ctxPool) {
        return ctxPool.firstCtx();
    }

    private static PackData packDataFor(WorldInfo worldInfo) {
        return CrusstyChunkGenerator.packDataFor(worldInfo.getName());
    }

    private static PackData packDataFor(String string2) {
        return !DP_NATIVE ? null : PACK_CACHE.computeIfAbsent(string2, string -> CrusstyChunkGenerator.extractPackData(string));
    }

    static Map<String, float[]> packBiomeTemps(String string2) {
        if (string2 == null || !DP_NATIVE) {
            return null;
        }
        return PACK_BIOME_TEMPS.computeIfAbsent(string2, string -> {
            HashMap<CallSite, float[]> hashMap = new HashMap<CallSite, float[]>();
            PackData packData = CrusstyChunkGenerator.packDataFor(string);
            if (packData != null) {
                for (int i = 0; i < packData.paths().length; ++i) {
                    String string2 = packData.paths()[i];
                    int n = string2.indexOf("/worldgen/biome/");
                    if (n < 0 || !string2.endsWith(".json")) continue;
                    String string3 = string2.substring(0, n) + ":" + string2.substring(n + "/worldgen/biome/".length(), string2.length() - 5);
                    try {
                        String string4 = new String(packData.blobs()[i], StandardCharsets.UTF_8);
                        float f = CrusstyChunkGenerator.topLevelFloat(string4, "temperature");
                        boolean bl = "frozen".equals(CrusstyChunkGenerator.topLevelString(string4, "temperature_modifier"));
                        if (Float.isNaN(f)) continue;
                        hashMap.put((CallSite)((Object)string3), new float[]{f, bl ? 1.0f : 0.0f});
                        continue;
                    }
                    catch (Throwable throwable) {
                        Logger.getLogger("CrusstyGen").warning("pack biome temps: " + string3 + " parse failed: " + String.valueOf(throwable));
                    }
                }
            }
            Logger.getLogger("CrusstyGen").info("pack biome climate table: " + hashMap.size() + " biomes from datapack assets");
            return hashMap;
        });
    }

    private static float topLevelFloat(String string, String string2) {
        int[] nArray = CrusstyChunkGenerator.topLevelValueSpan(string, string2);
        if (nArray == null) {
            return Float.NaN;
        }
        try {
            return Float.parseFloat(string.substring(nArray[0], nArray[1]).trim());
        }
        catch (Throwable throwable) {
            return Float.NaN;
        }
    }

    private static String topLevelString(String string, String string2) {
        int[] nArray = CrusstyChunkGenerator.topLevelValueSpan(string, string2);
        return nArray == null ? null : string.substring(nArray[0], nArray[1]).trim();
    }

    private static int[] topLevelValueSpan(String string, String string2) {
        String string3 = "\"" + string2 + "\"";
        int n = 0;
        int n2 = string.length();
        if ((n = string.indexOf(string3, n)) >= 0) {
            int n3;
            int n4 = string.indexOf(":", n + string3.length());
            if (n4 < 0) {
                return null;
            }
            ++n4;
            while (n4 < n2 && (string.charAt(n4) == ' ' || string.charAt(n4) == '\t')) {
                ++n4;
            }
            if (n4 >= n2) {
                return null;
            }
            if (string.charAt(n4) == '\"') {
                int n5 = string.indexOf(34, n4 + 1);
                while (n5 > 0 && string.charAt(n5 - 1) == '\\') {
                    n5 = string.indexOf(34, n5 + 1);
                }
                if (n5 < 0) {
                    return null;
                }
                return new int[]{n4 + 1, n5};
            }
            for (n3 = n4; n3 < n2 && ",}]\n\r".indexOf(string.charAt(n3)) < 0; ++n3) {
            }
            return new int[]{n4, n3};
        }
        return null;
    }

    private static PackData extractPackData(String string) {
        File file;
        try {
            file = new File(Bukkit.getWorldContainer(), string);
        }
        catch (Throwable throwable) {
            return null;
        }
        File file2 = new File(file, "datapacks");
        if (!file2.isDirectory()) {
            return null;
        }
        File[] fileArray = file2.listFiles();
        if (fileArray != null && fileArray.length != 0) {
            int n;
            Arrays.sort(fileArray, Comparator.comparing(File::getName));
            TreeMap<String, byte[]> treeMap = new TreeMap<String, byte[]>();
            try {
                for (File file3 : fileArray) {
                    Stream<Path> stream;
                    Iterator<Object> iterator;
                    Object object2;
                    List<String> list;
                    Object object3;
                    if (file3.getName().startsWith("disabled_")) continue;
                    if (!file3.isFile() || !file3.getName().endsWith(".zip") && !file3.getName().endsWith(".dpz")) {
                        if (!file3.isDirectory()) continue;
                        object3 = file3.toPath();
                        list = CrusstyChunkGenerator.activeOverlaysDir((Path)object3);
                        object2 = new TreeMap();
                        iterator = Files.walk((Path)object3, new FileVisitOption[0]);
                        try {
                            iterator.filter(path -> Files.isRegularFile(path, new LinkOption[0])).sorted().forEach(arg_0 -> CrusstyChunkGenerator.lambda$extractPackData$1((Path)object3, (TreeMap)object2, arg_0));
                        }
                        finally {
                            if (iterator != null) {
                                iterator.close();
                            }
                        }
                        for (String string2 : list) {
                            Path path2 = object3.resolve(string2);
                            if (!Files.isDirectory(path2, new LinkOption[0])) continue;
                            stream = Files.walk(path2, new FileVisitOption[0]);
                            try {
                                stream.filter(path -> Files.isRegularFile(path, new LinkOption[0])).sorted().forEach(arg_0 -> CrusstyChunkGenerator.lambda$extractPackData$3(path2, string2, (TreeMap)object2, arg_0));
                            }
                            finally {
                                if (stream == null) continue;
                                stream.close();
                            }
                        }
                        for (Map.Entry entry : ((TreeMap)object2).entrySet()) {
                            treeMap.put((String)entry.getKey(), (byte[])entry.getValue());
                        }
                        continue;
                    }
                    object3 = new ZipFile(file3);
                    try {
                        list = Collections.list(((ZipFile)object3).entries());
                        ((ArrayList)list).sort(Comparator.comparing(ZipEntry::getName));
                        object2 = CrusstyChunkGenerator.activeOverlays((ZipFile)object3, list);
                        iterator = new TreeMap();
                        for (ZipEntry zipEntry : list) {
                            if (zipEntry.isDirectory() || (stream = CrusstyChunkGenerator.packRel(zipEntry.getName())) == null) continue;
                            ((TreeMap)((Object)iterator)).put(stream, ((ZipFile)object3).getInputStream(zipEntry).readAllBytes());
                        }
                        Iterator iterator2 = object2.iterator();
                        while (iterator2.hasNext()) {
                            String string3 = (String)iterator2.next();
                            stream = string3 + "/data/";
                            for (ZipEntry zipEntry : list) {
                                String string4;
                                if (zipEntry.isDirectory() || !zipEntry.getName().startsWith((String)((Object)stream)) || (string4 = CrusstyChunkGenerator.packRel(zipEntry.getName().substring(string3.length() + 1))) == null) continue;
                                ((TreeMap)((Object)iterator)).put(string4, ((ZipFile)object3).getInputStream(zipEntry).readAllBytes());
                            }
                        }
                        for (Map.Entry entry : ((TreeMap)((Object)iterator)).entrySet()) {
                            treeMap.put((String)entry.getKey(), (byte[])entry.getValue());
                        }
                    }
                    finally {
                        ((ZipFile)object3).close();
                    }
                }
            }
            catch (Throwable throwable) {
                Logger.getLogger("CrusstyGen").warning("datapack asset scan failed; embedded vanilla in use: " + String.valueOf(throwable));
                return null;
            }
            if (treeMap.isEmpty()) {
                return null;
            }
            Object[] objectArray = treeMap.keySet().toArray(new String[0]);
            byte[][] byArrayArray = new byte[objectArray.length][];
            for (n = 0; n < objectArray.length; ++n) {
                byArrayArray[n] = (byte[])treeMap.get(objectArray[n]);
            }
            n = 0;
            for (int i = 0; i < objectArray.length; ++i) {
                n = 31 * n + ((String)objectArray[i]).hashCode();
                n = 31 * n + byArrayArray[i].length;
            }
            Logger.getLogger("CrusstyGen").info("datapack worldgen assets: " + objectArray.length + " files from " + String.valueOf(file2));
            return new PackData((String[])objectArray, byArrayArray, n);
        }
        return null;
    }

    private static String packRel(String string) {
        if (string.startsWith("data/") && string.endsWith(".json")) {
            String string2 = string.substring("data/".length());
            boolean bl = string2.contains("/worldgen/noise_settings/") || string2.contains("/worldgen/density_function/") || string2.contains("/worldgen/noise/") || string2.contains("/worldgen/biome/") || string2.contains("/worldgen/configured_feature/") || string2.contains("/worldgen/placed_feature/") || string2.contains("/worldgen/configured_carver/") || string2.contains("/tags/block/") || string2.endsWith("/dimension/overworld.json");
            return bl ? string2 : null;
        }
        return null;
    }

    private static List<String> activeOverlays(ZipFile zipFile, List<? extends ZipEntry> list) {
        ArrayList<String> arrayList = new ArrayList<String>();
        try {
            for (ZipEntry zipEntry : list) {
                if (!zipEntry.getName().equals("pack.mcmeta")) continue;
                String string = new String(zipFile.getInputStream(zipEntry).readAllBytes(), StandardCharsets.UTF_8);
                return CrusstyChunkGenerator.parseOverlays(string, arrayList);
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        return arrayList;
    }

    private static List<String> activeOverlaysDir(Path path) {
        ArrayList<String> arrayList = new ArrayList<String>();
        try {
            Path path2 = path.resolve("pack.mcmeta");
            if (Files.isRegularFile(path2, new LinkOption[0])) {
                String string = Files.readString(path2);
                return CrusstyChunkGenerator.parseOverlays(string, arrayList);
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        return arrayList;
    }

    private static List<String> parseOverlays(String string, List<String> list) {
        try {
            JsonScanner jsonScanner = new JsonScanner(string);
            int n = jsonScanner.findKey("overlays");
            if (n < 0) {
                return list;
            }
            int n2 = jsonScanner.findKeyFrom("entries", n);
            if (n2 < 0) {
                return list;
            }
            int n3 = jsonScanner.indexOfNonWs(n2 + 9);
            if (n3 < 0 || jsonScanner.charAt(n3) != ':') {
                return list;
            }
            if ((n3 = jsonScanner.indexOfNonWs(n3 + 1)) < 0 || jsonScanner.charAt(n3) != '[') {
                return list;
            }
            int n4 = 0;
            int n5 = 0;
            Integer n6 = null;
            Integer n7 = null;
            String string2 = null;
            String string3 = null;
            StringBuilder stringBuilder = new StringBuilder();
            int n8 = jsonScanner.indexOfNonWs(n3 + 1);
            while (n8 >= 0 && n8 < jsonScanner.len()) {
                int n9;
                char c = jsonScanner.charAt(n8);
                if (c == '\"') {
                    n9 = jsonScanner.findStringEnd(n8);
                    if (n9 >= 0) {
                        stringBuilder.setLength(0);
                        stringBuilder.append(jsonScanner.slice(n8 + 1, n9 - 1));
                        n8 = n9;
                        if (string3 == null) {
                            string3 = stringBuilder.toString();
                            continue;
                        }
                        if (!"directory".equals(string3)) continue;
                        string2 = stringBuilder.toString();
                        continue;
                    }
                    break;
                }
                if (c == '{') {
                    ++n4;
                    string3 = null;
                    n6 = null;
                    n7 = null;
                    string2 = null;
                    ++n8;
                    continue;
                }
                if (c == '}') {
                    if (n4 != 0) {
                        if (--n4 == 0) {
                            if (string2 != null && n6 != null && n7 != null && PACK_FORMAT >= n6 && PACK_FORMAT <= n7) {
                                list.add(string2);
                            }
                            string3 = null;
                            n6 = null;
                            n7 = null;
                            string2 = null;
                        }
                        ++n8;
                        continue;
                    }
                    break;
                }
                if (c == '[') {
                    ++n5;
                    ++n8;
                    continue;
                }
                if (c == ']') {
                    if (n5 > 0) {
                        --n5;
                    }
                    ++n8;
                    continue;
                }
                if (c == ':') {
                    ++n8;
                    continue;
                }
                if (c == ',') {
                    if (n5 == 0) {
                        string3 = null;
                    }
                    ++n8;
                    continue;
                }
                if (!Character.isDigit(c) && c != '-' && c != '+') {
                    ++n8;
                    continue;
                }
                for (n9 = n8; n9 < jsonScanner.len() && (Character.isDigit(jsonScanner.charAt(n9)) || "+-".indexOf(jsonScanner.charAt(n9)) >= 0); ++n9) {
                }
                Integer n10 = null;
                try {
                    n10 = Integer.parseInt(jsonScanner.slice(n8, n9));
                }
                catch (NumberFormatException numberFormatException) {
                    // empty catch block
                }
                if (n10 != null && string3 != null) {
                    switch (string3) {
                        case "min_format": {
                            if (n6 != null) break;
                            n6 = n10;
                            break;
                        }
                        case "max_format": {
                            if (n7 != null) break;
                            n7 = n10;
                            break;
                        }
                        case "formats": {
                            if (n6 == null) {
                                n6 = n10;
                                break;
                            }
                            if (n7 != null) break;
                            n7 = n10;
                        }
                    }
                }
                n8 = n9;
            }
        }
        catch (Throwable throwable) {
            Logger.getLogger("CrusstyGen").warning("pack.mcmeta overlay parse failed (root data/ only): " + String.valueOf(throwable));
        }
        return list;
    }

    static void onWorldLoad(World world) {
        try {
            Object object;
            long l2 = world.getSeed();
            int n3 = world.getMinHeight();
            int n4 = world.getMaxHeight() - world.getMinHeight();
            CtxPool ctxPool = CrusstyChunkGenerator.poolForNamed(world.getName(), l2, n3, n4);
            CrusstyChunkGenerator.setupSurface(ctxPool, world);
            CrusstyChunkGenerator.setupDeco(ctxPool, world);
            CrusstyChunkGenerator.setupOre(ctxPool, world);
            try {
                world.getPopulators().add(new BlockPopulator(){

                    public void populate(WorldInfo worldInfo, Random random, int n, int n2, LimitedRegion limitedRegion) {
                        GenStats.noteDeco(n, n2);
                    }
                });
            }
            catch (Throwable throwable) {
                Logger.getLogger("CrusstyGen").warning("deco marker registration failed (window deco counters stay empty): " + String.valueOf(throwable));
            }
            if (NATIVE_CARVERS && !"world_the_end".equals(world.getName())) {
                if (CARVE_IN_FILL) {
                    try {
                        ChunkGenNative.carverSetEnabled(0L, true);
                    }
                    catch (Throwable throwable) {
                        Logger.getLogger("CrusstyGen").warning("carverSetEnabled failed (legacy lane stays): " + String.valueOf(throwable));
                    }
                } else {
                    try {
                        object = Class.forName("com.planeta.crussty.CarverDriver");
                        ((Class)object).getMethod("setup", World.class, Long.TYPE).invoke(null, world, l2);
                    }
                    catch (Throwable throwable) {
                        Logger.getLogger("CrusstyGen").warning("native carvers setup failed (vanilla carvers stay): " + String.valueOf(throwable));
                    }
                }
            }
            if ("1".equals(System.getenv("CRUS_LIGHT_DIVERT"))) {
                try {
                    object = Class.forName("com.planeta.crussty.LightDivert");
                    ((Class)object).getMethod("setup", World.class).invoke(null, world);
                }
                catch (Throwable throwable) {
                    Logger.getLogger("CrusstyGen").warning("light divert setup failed (full light stays): " + String.valueOf(throwable));
                }
            }
            if ((object = ChunkGenNative.ctxBiomeNames(ctxPool.firstCtx())) == null) {
                Logger.getLogger("CrusstyGen").info("world '" + world.getName() + "': no native biome source (vanilla biomes stay)");
                return;
            }
            int n5 = n4 / 16;
            int n6 = n3 / 4;
            CrusstyFiller crusstyFiller = (l, n, n2, nArray) -> {
                long l2 = System.nanoTime();
                long l3 = GenStats.threadCpuNano();
                int n3 = ChunkGenNative.fillBiomes(ctxPool.firstCtx(), n, n2, nArray);
                GenStats.BIOME_TOTAL.addAndGet(System.nanoTime() - l2);
                GenStats.BIOME_CPU.addAndGet(GenStats.threadCpuNano() - l3);
                GenStats.BIOME_N.incrementAndGet();
                return n3;
            };
            Class<?> clazz = Class.forName("com.planeta.crussty.BiomeSwap");
            clazz.getMethod("apply", World.class, CrusstyFiller.class, String[].class, Integer.TYPE, Integer.TYPE, Long.TYPE).invoke(null, world, crusstyFiller, object, n5, n6, ctxPool.firstCtx());
            Logger.getLogger("CrusstyGen").info("world '" + world.getName() + "': native biome source active (" + ((Object)object).length + " biomes)");
        }
        catch (Throwable throwable) {
            Throwable throwable2;
            for (throwable2 = throwable; throwable2.getCause() != null && throwable2.getCause() != throwable2; throwable2 = throwable2.getCause()) {
            }
            Logger.getLogger("CrusstyGen").warning("native biome source swap failed; vanilla biomes stay: " + String.valueOf(throwable2));
            for (int i = 0; i < 6 && throwable2.getStackTrace() != null && i < throwable2.getStackTrace().length; ++i) {
                Logger.getLogger("CrusstyGen").warning("  at " + String.valueOf(throwable2.getStackTrace()[i]));
            }
        }
    }

    private static int resolveSeaLevel(WorldInfo worldInfo) {
        return CrusstyChunkGenerator.resolveSeaLevel(worldInfo.getName());
    }

    private static int resolveSeaLevel(String string2) {
        return SEA_CACHE.computeIfAbsent(string2, string -> {
            try {
                Object object;
                int n;
                String string2;
                World world = Bukkit.getWorld((String)string);
                if (world == null) {
                    return 63;
                }
                Object object2 = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
                Object object3 = object2.getClass().getMethod("getChunkSource", new Class[0]).invoke(object2, new Object[0]);
                Object object4 = object3.getClass().getMethod("getGenerator", new Class[0]).invoke(object3, new Object[0]);
                for (int i = 0; i < 4 && object4 != null && !(string2 = object4.getClass().getSimpleName()).equals("NoiseBasedChunkGenerator"); ++i) {
                    try {
                        object4 = object4.getClass().getMethod("getDelegate", new Class[0]).invoke(object4, new Object[0]);
                        continue;
                    }
                    catch (NoSuchMethodException noSuchMethodException) {
                        break;
                    }
                }
                if (object4 != null && (n = ((Integer)(object = object4.getClass().getMethod("getSeaLevel", new Class[0]).invoke(object4, new Object[0]))).intValue()) >= 0 && n <= 320) {
                    Logger.getLogger("CrusstyGen").info("sea level resolved from NMS generator: " + n);
                    return n;
                }
            }
            catch (Throwable throwable) {
                Logger.getLogger("CrusstyGen").warning("sea level resolution failed, using 63: " + String.valueOf(throwable));
            }
            return 63;
        });
    }

    private static int fillMarginLight() {
        try {
            return Integer.parseInt(Objects.requireNonNullElse(System.getenv("CRUS_FILL_MARGIN_LIGHT"), "2").trim());
        }
        catch (Throwable throwable) {
            return 2;
        }
    }

    static long fillMarginSkipped() {
        return FILL_MARGIN_SKIPPED;
    }

    static int directServedSize() {
        int n = 0;
        for (CrusstyChunkGenerator crusstyChunkGenerator : DIRECT_INSTANCES.values()) {
            n += crusstyChunkGenerator.directServed.size();
        }
        return n;
    }

    static int directCacheSize() {
        int n = 0;
        for (CrusstyChunkGenerator crusstyChunkGenerator : DIRECT_INSTANCES.values()) {
            n += crusstyChunkGenerator.directCache.size();
        }
        return n;
    }

    private static boolean marginLight(int n, int n2) {
        if (FILL_MARGIN_LIGHT <= 0) {
            return false;
        }
        int[] nArray = GenStats.windowRect();
        if (nArray == null) {
            return false;
        }
        int n3 = n < nArray[0] ? nArray[0] - n : Math.max(0, n - (nArray[0] + nArray[2]));
        int n4 = n2 < nArray[1] ? nArray[1] - n2 : Math.max(0, n2 - (nArray[1] + nArray[2]));
        return Math.max(n3, n4) >= FILL_MARGIN_LIGHT;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public void generateNoise(WorldInfo worldInfo, Random random, int n, int n2, ChunkGenerator.ChunkData chunkData) {
        if (CrusstyChunkGenerator.marginLight(n, n2)) {
            ++FILL_MARGIN_SKIPPED;
        } else {
            long l;
            long l2;
            int n3;
            long l3 = System.nanoTime();
            long l4 = worldInfo.getSeed();
            int n4 = worldInfo.getMinHeight();
            int n5 = worldInfo.getMaxHeight() - worldInfo.getMinHeight();
            CtxPool ctxPool = CrusstyChunkGenerator.poolFor(worldInfo, l4, n4, n5);
            ReentrantLock[] reentrantLockArray = new ReentrantLock[1];
            if (DIRECT_ENABLED) {
                DIRECT_INSTANCES.put(worldInfo.getName(), this);
            }
            short[] sArray = this.buf.get();
            long[] lArray = MARK_BUF.get();
            int[] nArray = Arrays.copyOf(BEARD_EMPTY, BEARD_EMPTY.length);
            long l5 = 0L;
            if (!bridgeReady && !bridgeBroken) {
                CrusstyChunkGenerator.initBridge(chunkData);
            }
            if (!NATIVE_SURFACE && !surfaceRetried && ctxPool.hasPacks) {
                CrusstyChunkGenerator.retrySurface(ctxPool, worldInfo);
            }
            if (DIRECT_ENABLED && !this.directFailed) {
                this.ensureDirectDriver(worldInfo, ctxPool);
                if (!PREWARM_ONLY) {
                    this.directEnqueueNeighbors(n, n2);
                }
            }
            CachedFill cachedFill = null;
            PackScratch packScratch = null;
            Prebuilt prebuilt = null;
            boolean bl = false;
            if (DIRECT_ENABLED && !this.directFailed && (cachedFill = this.directTake(n, n2)) != null && BEARD_ENABLED) {
                long l6 = System.nanoTime();
                nArray = CrusstyChunkGenerator.collectBeard(worldInfo, n, n2, chunkData);
                l5 = System.nanoTime() - l6;
                bl = true;
                if (CrusstyChunkGenerator.beardHasPieces(nArray)) {
                    cachedFill = null;
                }
            }
            if (cachedFill != null) {
                PackScratch packScratch2;
                sArray = cachedFill.out;
                lArray = cachedFill.marks;
                n3 = cachedFill.nMarks;
                l2 = 0L;
                DIRECT_HITS.incrementAndGet();
                this.directMarkServed(n, n2);
                if (cachedFill.pb != null && PREBUILT_ON) {
                    prebuilt = cachedFill.pb;
                } else if (PACK_ON && (packScratch2 = CrusstyChunkGenerator.tryBuildPackTables(chunkData)) != null && ChunkGenNative.packSections(sArray, packScratch2.globalBits, packScratch2.globalId, packScratch2.matTickingB, packScratch2.matFluidTickingB, packScratch2.matSpecialB, packScratch2.known, packScratch2.opaque, packScratch2.hmapWords, packScratch2.secMeta, packScratch2.words, packScratch2.palIds, packScratch2.counters, packScratch2.tickPos, packScratch2.tickOff) == 0) {
                    packScratch = packScratch2;
                }
            } else {
                long l7;
                if (DIRECT_ENABLED) {
                    DIRECT_LIVE.incrementAndGet();
                    this.directMarkServed(n, n2);
                }
                if (BEARD_ENABLED && !bl) {
                    l7 = System.nanoTime();
                    nArray = CrusstyChunkGenerator.collectBeard(worldInfo, n, n2, chunkData);
                    l5 = System.nanoTime() - l7;
                }
                l7 = ctxPool.acquire(reentrantLockArray);
                l = System.nanoTime();
                try {
                    PackScratch packScratch3;
                    PackScratch packScratch4 = packScratch3 = PACK_ON ? CrusstyChunkGenerator.tryBuildPackTables(chunkData) : null;
                    if (packScratch3 != null) {
                        n3 = ChunkGenNative.fillBeardPack(l7, n, n2, sArray, lArray, nArray, packScratch3.globalBits, packScratch3.globalId, packScratch3.matTickingB, packScratch3.matFluidTickingB, packScratch3.matSpecialB, packScratch3.known, packScratch3.opaque, packScratch3.hmapWords, packScratch3.secMeta, packScratch3.words, packScratch3.palIds, packScratch3.counters, packScratch3.tickPos, packScratch3.tickOff);
                        if (packScratch3.secMeta[0] >= 0) {
                            packScratch = packScratch3;
                        }
                    } else {
                        n3 = ChunkGenNative.fillBeard(l7, n, n2, sArray, lArray, nArray);
                    }
                }
                finally {
                    reentrantLockArray[0].unlock();
                }
                l2 = System.nanoTime() - l;
            }
            if (!bulkReady && !bulkBroken) {
                if (cachedChunkDataClass == null) {
                    cachedChunkDataClass = chunkData.getClass();
                }
                CrusstyChunkGenerator.initBulk();
            }
            long l8 = System.nanoTime();
            if (prebuilt != null) {
                CrusstyChunkGenerator.layoutPrebuilt(chunkData, n4, n5, sArray, prebuilt);
            } else if (packScratch != null) {
                CrusstyChunkGenerator.layoutPack(chunkData, n4, n5, sArray, packScratch);
            } else {
                CrusstyChunkGenerator.layout(chunkData, n4, n5, sArray);
            }
            l = System.nanoTime() - l8;
            long l9 = System.nanoTime();
            CrusstyChunkGenerator.markFluidUpdates(chunkData, lArray, n3);
            long l10 = System.nanoTime() - l9;
            GenStats.record(System.nanoTime() - l3, l2, l, l5, l10, n, n2);
        }
    }

    private CachedFill directTake(int n, int n2) {
        Long l = CrusstyChunkGenerator.directKey(n, n2);
        CachedFill cachedFill = this.directCache.remove(l);
        if (cachedFill == null && this.directBusy.containsKey(l)) {
            for (int i = 0; i < 60 && this.directBusy.containsKey(l); ++i) {
                LockSupport.parkNanos(300000L);
                cachedFill = this.directCache.remove(l);
                if (cachedFill != null) break;
            }
        }
        return cachedFill;
    }

    private void directEnqueueNeighbors(int n, int n2) {
        int n3 = DIRECT_RING;
        if (this.directQueued.get() < 256) {
            for (int i = -n3; i <= n3; ++i) {
                for (int j = -n3; j <= n3; ++j) {
                    int n4;
                    int n5;
                    Long l;
                    if (i == 0 && j == 0 || this.directServed.containsKey(l = Long.valueOf(CrusstyChunkGenerator.directKey(n5 = n + i, n4 = n2 + j))) || this.directCache.containsKey(l) || this.directBusy.containsKey(l)) continue;
                    if (this.directQueued.get() >= DIRECT_QUEUE_CAP) {
                        return;
                    }
                    if (this.directCache.size() >= DIRECT_MAX) {
                        this.directEvictFifo();
                    }
                    this.directQueued.incrementAndGet();
                    this.directQueue.offer(new long[]{n5, n4});
                }
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private void ensureDirectDriver(WorldInfo worldInfo, CtxPool ctxPool) {
        if (!(this.directThread != null && this.directThread.isAlive() || ctxPool.hasPacks && !surfaceRetried && !NATIVE_SURFACE)) {
            CrusstyChunkGenerator crusstyChunkGenerator = this;
            synchronized (crusstyChunkGenerator) {
                if (this.directThread == null || !this.directThread.isAlive()) {
                    String string = worldInfo.getName();
                    int n = Math.max(1, CrusstyChunkGenerator.directEnv("CRUS_DIRECT_THREADS", 2));
                    Thread thread = null;
                    for (int i = 0; i < n; ++i) {
                        Thread thread2 = new Thread(() -> this.directDrive(worldInfo, ctxPool, string), "crussty-direct-" + string + "-" + i);
                        thread2.setDaemon(true);
                        thread2.setPriority(5);
                        if (thread == null) {
                            thread = thread2;
                        }
                        thread2.start();
                    }
                    this.directThread = thread;
                    this.directWorldInfo = worldInfo;
                    this.directPool = ctxPool;
                    LOG.info("direct-prefetch drivers started (threads=" + n + " ring=" + DIRECT_RING + " max=" + DIRECT_MAX + " queue=256)");
                }
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     * Unable to fully structure code
     */
    private void directDrive(WorldInfo var1_1, CtxPool var2_2, String var3_3) {
        var4_4 = 0;
        var5_5 = System.nanoTime();
        var7_6 = new long[65536];
        var8_7 = new ReentrantLock[1];
        var9_8 = Math.max(1, CrusstyChunkGenerator.DIRECT_BATCH);
        var10_9 = new int[var9_8 * 2];
        var11_10 = new short[var9_8 * 98304];
        var12_11 = new long[var9_8 * 65536];
        var13_12 = new int[var9_8];
        block14: while (true) {
            block28: {
                if (GenStats.windowRect() != null) {
                    LockSupport.parkNanos(100000000L);
                    continue;
                }
                var14_13 = 0;
                while (var14_13 < var9_8 && (var15_14 = this.directQueue.poll()) != null) {
                    this.directQueued.decrementAndGet();
                    var16_16 = (int)var15_14[0];
                    var17_20 = (int)var15_14[1];
                    var18_22 = CrusstyChunkGenerator.directKey(var16_16, var17_20);
                    if (this.directServed.containsKey(var18_22) || this.directCache.containsKey(var18_22) || this.directBusy.putIfAbsent(var18_22, Boolean.TRUE) != null) continue;
                    var10_9[var14_13 * 2] = var16_16;
                    var10_9[var14_13 * 2 + 1] = var17_20;
                    ++var14_13;
                }
                if (var14_13 == 0) {
                    if (System.nanoTime() - var5_5 > 10000000000L) {
                        var5_5 = System.nanoTime();
                        CrusstyChunkGenerator.LOG.info("direct-prefetch: hits=" + CrusstyChunkGenerator.DIRECT_HITS.get() + " live=" + CrusstyChunkGenerator.DIRECT_LIVE.get() + " batchfills=" + CrusstyChunkGenerator.DIRECT_BATCH_FILLS.get() + " cache=" + this.directCache.size());
                    }
                    LockSupport.parkNanos(20000000L);
                    continue;
                }
                while (true) {
                    var15_15 = false;
                    try {
                        var15_15 = true;
                        if (var14_13 > 0 && this.directCache.size() >= CrusstyChunkGenerator.DIRECT_MAX) {
                            this.directBusy.remove(CrusstyChunkGenerator.directKey(var10_9[(var14_13 - 1) * 2], var10_9[(var14_13 - 1) * 2 + 1]));
                            --var14_13;
                            continue;
                        }
                        if (var14_13 == 0) {
                            var15_15 = false;
                            break block28;
                        }
                        var16_16 = 0;
                        var17_21 = var2_2.acquire(var8_7);
                        try {
                            var19_24 = var14_13 == var9_8 ? var10_9 : Arrays.copyOfRange(var10_9, 0, var14_13 * 2);
                            var16_16 = ChunkGenNative.fillBatch(var17_21, var19_24, var11_10, var12_11, var13_12, 2);
                        }
                        finally {
                            var8_7[0].unlock();
                        }
                        var19_23 = 0;
                        var20_25 = var16_16 > 0 ? var16_16 : var14_13;
                        CrusstyChunkGenerator.DIRECT_BATCH_FILLS.addAndGet(var20_25);
                        for (var21_27 = 0; var21_27 < var20_25; ++var21_27) {
                            var22_28 = var10_9[var21_27 * 2];
                            var23_29 = var10_9[var21_27 * 2 + 1];
                            var24_30 = var13_12[var21_27];
                            var25_31 = Arrays.copyOfRange(var11_10, var21_27 * 98304, (var21_27 + 1) * 98304);
                            var26_32 = Arrays.copyOfRange(var12_11, var19_23, var19_23 + var24_30);
                            var19_23 += var24_30;
                            var27_33 = CrusstyChunkGenerator.directKey(var22_28, var23_29);
                            if (this.directServed.containsKey(var27_33)) continue;
                            var28_34 = new CachedFill(var25_31, var26_32, var24_30);
                            var28_34.pb = CrusstyChunkGenerator.tryPrebuild(var25_31);
                            this.directCache.put(var27_33, var28_34);
                            var29_35 = this.directOrderLock;
                            synchronized (var29_35) {
                                this.directOrder.addLast(var27_33);
                                continue;
                            }
                        }
                        for (var21_27 = var20_25; var21_27 < var14_13; ++var21_27) {
                            this.directBusy.remove(CrusstyChunkGenerator.directKey(var10_9[var21_27 * 2], var10_9[var21_27 * 2 + 1]));
                        }
                        var4_4 = 0;
                        var15_15 = false;
                    }
                    catch (Throwable var16_17) {
                        if (++var4_4 >= 3) {
                            CrusstyChunkGenerator.LOG.warning("direct-prefetch driver parked after failures: " + String.valueOf(var16_17));
                            this.directFailed = true;
                            var15_15 = false;
                        }
                        var15_15 = false;
                    }
                    finally {
                        if (!var15_15) continue;
                        for (var16_16 = 0; var16_16 < var14_13; ++var16_16) {
                            this.directBusy.remove(CrusstyChunkGenerator.directKey(var10_9[var16_16 * 2], var10_9[var16_16 * 2 + 1]));
                        }
                        continue;
                    }
                    break;
                }
                var16_16 = 0;
                while (true) {
                    if (var16_16 >= var14_13) continue block14;
                    this.directBusy.remove(CrusstyChunkGenerator.directKey(var10_9[var16_16 * 2], var10_9[var16_16 * 2 + 1]));
                    ++var16_16;
                }
            }
            var16_16 = 0;
            while (true) {
                if (var16_16 < var14_13) ** break;
                continue block14;
                this.directBusy.remove(CrusstyChunkGenerator.directKey(var10_9[var16_16 * 2], var10_9[var16_16 * 2 + 1]));
                ++var16_16;
            }
            break;
        }
    }

    private static void layout(ChunkGenerator.ChunkData chunkData, int n, int n2, short[] sArray) {
        if (bulkReady) {
            CrusstyChunkGenerator.layoutBulk(chunkData, n, n2, sArray, GenStats.MATERIALS);
        } else {
            CrusstyChunkGenerator.layoutV1(chunkData, n, n2, sArray, GenStats.MATERIALS);
        }
    }

    private static void layoutV1(ChunkGenerator.ChunkData chunkData, int n, int n2, short[] sArray, Material[] materialArray) {
        int n3 = 0;
        for (int i = 0; i < n2; ++i) {
            for (int j = 0; j < 16; ++j) {
                for (int k = 0; k < 16; ++k) {
                    Material material;
                    short s;
                    if ((s = sArray[n3++]) == 0) continue;
                    Material material2 = material = s < materialArray.length ? materialArray[s] : null;
                    if (material == null) continue;
                    chunkData.setBlock(k, i + n, j, material);
                }
            }
        }
    }

    private static Unsafe locateUnsafe() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe)field.get(null);
        }
        catch (Throwable throwable) {
            return null;
        }
    }

    private static Object unsafeGetObj(long l, Object object) {
        return UNSAFE.getObject(object, l);
    }

    private static MethodHandle repairGetter(Field field) {
        try {
            field.setAccessible(true);
            return MethodHandles.lookup().unreflectGetter(field);
        }
        catch (Throwable throwable) {
            try {
                return MethodHandles.privateLookupIn(field.getDeclaringClass(), MethodHandles.lookup()).unreflectGetter(field);
            }
            catch (Throwable throwable2) {
                if (UNSAFE != null && !Modifier.isStatic(field.getModifiers())) {
                    try {
                        long l = UNSAFE.objectFieldOffset(field);
                        MethodHandle methodHandle = MethodHandles.lookup().findStatic(CrusstyChunkGenerator.class, "unsafeGetObj", MethodType.methodType(Object.class, Long.TYPE, Object.class));
                        return MethodHandles.insertArguments(methodHandle, 0, l);
                    }
                    catch (Throwable throwable3) {
                        // empty catch block
                    }
                }
                return null;
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static boolean initBulk() {
        Object object = BULK_LOCK;
        synchronized (object) {
            if (!bulkReady && !bulkBroken) {
                try {
                    Object object2;
                    Object object3;
                    Method method;
                    Class<?> clazz;
                    Class<?> clazz2;
                    Object object4;
                    Class<?> clazz3;
                    Object object5;
                    Class<?> clazz4 = Class.forName("org.bukkit.craftbukkit.generator.CraftChunkData");
                    mGetHandle = clazz4.getMethod("getHandle", new Class[0]);
                    Class<?> clazz5 = Class.forName("net.minecraft.world.level.chunk.ChunkAccess");
                    mGetSectionsAcc = clazz5.getMethod("getSections", new Class[0]);
                    Class<?> clazz6 = Class.forName("net.minecraft.world.level.chunk.LevelChunkSection");
                    Field field = clazz6.getDeclaredField("states");
                    field.setAccessible(true);
                    Class<?> clazz7 = field.getType();
                    mFillState = clazz7.getMethod("getAndSetUnchecked", Integer.TYPE, Integer.TYPE, Integer.TYPE, Object.class);
                    bulkRegistryObj = object5 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);
                    try {
                        clazz3 = Class.forName("net.minecraft.world.level.chunk.Strategy");
                    }
                    catch (ClassNotFoundException classNotFoundException) {
                        clazz3 = Class.forName("net.minecraft.world.level.chunk.PalettedContainer$Strategy");
                    }
                    try {
                        object4 = clazz3.getMethod("createForBlockStates", Class.forName("net.minecraft.core.IdMap")).invoke(null, object5);
                    }
                    catch (Throwable throwable) {
                        object4 = clazz3.getField("SECTION_STATES").get(null);
                    }
                    try {
                        ctorPal = clazz7.getConstructor(Object.class, clazz3, Object[].class);
                        ctorPalPreset = true;
                    }
                    catch (NoSuchMethodException noSuchMethodException) {
                        ctorPal = clazz7.getConstructor(object5.getClass(), Object.class, clazz3);
                        ctorPalPreset = false;
                    }
                    sectionStrategyField = object4;
                    mGetAndSetUnch = clazz7.getMethod("getAndSetUnchecked", Integer.TYPE, Integer.TYPE, Integer.TYPE, Object.class);
                    fNonEmpty = clazz6.getDeclaredField("nonEmptyBlockCount");
                    fTickingBlock = clazz6.getDeclaredField("tickingBlockCount");
                    fTickingFluid = clazz6.getDeclaredField("tickingFluidCount");
                    fSpecial = clazz6.getDeclaredField("specialCollidingBlocks");
                    fTickingList = clazz6.getDeclaredField("tickingBlocks");
                    fTickingList.setAccessible(true);
                    try {
                        mTickingAdd = fTickingList.getType().getMethod("add", Short.TYPE);
                    }
                    catch (Throwable throwable) {
                        mTickingAdd = null;
                    }
                    try {
                        mTickingListClear = fTickingList.getType().getMethod("clear", new Class[0]);
                    }
                    catch (Throwable throwable) {
                        mTickingListClear = null;
                    }
                    fNonEmpty.setAccessible(true);
                    fTickingBlock.setAccessible(true);
                    fTickingFluid.setAccessible(true);
                    fSpecial.setAccessible(true);
                    fTickingList.setAccessible(true);
                    mhNonEmptySet = CrusstyChunkGenerator.unreflectSet(fNonEmpty);
                    mhTickingBlockSet = CrusstyChunkGenerator.unreflectSet(fTickingBlock);
                    mhTickingFluidSet = CrusstyChunkGenerator.unreflectSet(fTickingFluid);
                    mhSpecialSet = CrusstyChunkGenerator.unreflectSet(fSpecial);
                    mhTickingListGet = CrusstyChunkGenerator.unreflectGet(fTickingList);
                    try {
                        mhTickingListSet = CrusstyChunkGenerator.unreflectSet(fTickingList);
                    }
                    catch (Throwable throwable) {
                        mhTickingListSet = null;
                    }
                    try {
                        tickListCtor = fTickingList.getType().getDeclaredConstructor(new Class[0]);
                        tickListCtor.setAccessible(true);
                    }
                    catch (Throwable throwable) {
                        tickListCtor = null;
                    }
                    Class<?> clazz8 = Class.forName("ca.spottedleaf.moonrise.patches.collisions.CollisionUtil");
                    Class<?> clazz9 = Class.forName("net.minecraft.world.level.block.state.BlockBehaviour$BlockStateBase");
                    mSpecialPred = clazz8.getMethod("isSpecialCollidingBlock", clazz9);
                    Class<?> clazz10 = Class.forName("net.minecraft.world.level.levelgen.Heightmap");
                    fIsOpaque = clazz10.getDeclaredField("isOpaque");
                    fIsOpaque.setAccessible(true);
                    mhIsOpaqueGet = CrusstyChunkGenerator.unreflectGet(fIsOpaque);
                    mSetRawData = clazz10.getMethod("setRawData", Class.forName("net.minecraft.world.level.chunk.ChunkAccess"), Class.forName("net.minecraft.world.level.levelgen.Heightmap$Types"), long[].class);
                    mGetRawData = clazz10.getMethod("getRawData", new Class[0]);
                    fChunkHeightmaps = clazz5.getField("heightmaps");
                    mhChunkHmapsGet = CrusstyChunkGenerator.unreflectGet(fChunkHeightmaps);
                    Class<?> clazz11 = Class.forName("net.minecraft.world.level.block.Block");
                    mDefaultBlockState = clazz11.getMethod("defaultBlockState", new Class[0]);
                    try {
                        clazz2 = Class.forName("org.bukkit.craftbukkit.util.CraftBlockType");
                    }
                    catch (ClassNotFoundException classNotFoundException) {
                        clazz2 = Class.forName("org.bukkit.craftbukkit.block.CraftBlockType");
                    }
                    Method method2 = clazz2.getMethod("bukkitToMinecraft", Material.class);
                    Material[] materialArray = GenStats.MATERIALS;
                    Object[] objectArray = new Object[materialArray.length];
                    int n = 0;
                    for (int i = 0; i < materialArray.length; ++i) {
                        if (materialArray[i] == null) continue;
                        try {
                            clazz = method2.invoke(null, materialArray[i]);
                            objectArray[i] = mDefaultBlockState.invoke((Object)clazz, new Object[0]);
                            ++n;
                            continue;
                        }
                        catch (Throwable throwable) {
                            objectArray[i] = null;
                        }
                    }
                    if (n < 4) {
                        throw new IllegalStateException("material mapping failed");
                    }
                    sectionStatesById = objectArray;
                    bulkFieldStates = field;
                    mhBulkStatesGet = CrusstyChunkGenerator.unreflectGet(field);
                    if (TEST_BREAK_UNREFLECT) {
                        mhBulkStatesGet = null;
                        LOG.warning("[reflect] TEST hook: mhBulkStatesGet forced to null (CRUS_TEST_BREAK_UNREFLECT=1) \u2014 self-heal will engage");
                    }
                    fPalData = clazz7.getField("data");
                    mhPalDataSet = CrusstyChunkGenerator.unreflectSet(fPalData);
                    Class<?> clazz12 = Class.forName("net.minecraft.world.level.chunk.PalettedContainer$Data");
                    try {
                        clazz = Class.forName("net.minecraft.world.level.chunk.Configuration");
                    }
                    catch (ClassNotFoundException classNotFoundException) {
                        clazz = Class.forName("net.minecraft.world.level.chunk.PalettedContainer$Configuration");
                    }
                    ctorData = clazz12.getConstructor(clazz, Class.forName("net.minecraft.util.BitStorage"), Class.forName("net.minecraft.world.level.chunk.Palette"));
                    Class<?> clazz13 = Class.forName("net.minecraft.world.level.block.Blocks");
                    Object object6 = clazz13.getField("AIR").get(null);
                    Object object7 = mDefaultBlockState.invoke(object6, new Object[0]);
                    Object object8 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);
                    Object obj = ctorPalPreset ? ctorPal.newInstance(object7, sectionStrategyField, null) : ctorPal.newInstance(object8, object7, sectionStrategyField);
                    airState = object7;
                    Object object9 = fPalData.get(obj);
                    Method method3 = object9.getClass().getMethod("configuration", new Class[0]);
                    cfgSingleton = method3.invoke(object9, new Object[0]);
                    Method method4 = cfgSingleton.getClass().getMethod("factory", new Class[0]);
                    method4.setAccessible(true);
                    method3.setAccessible(true);
                    Method method5 = cfgSingleton.getClass().getMethod("bits", new Class[0]);
                    method5.setAccessible(true);
                    singletonBits = (Integer)method5.invoke(cfgSingleton, new Object[0]);
                    try {
                        mPalCreate = Class.forName("net.minecraft.world.level.chunk.Palette$Factory").getMethod("create", Integer.TYPE, List.class);
                        mPalCreate263 = true;
                    }
                    catch (NoSuchMethodException noSuchMethodException) {
                        mPalCreate = Class.forName("net.minecraft.world.level.chunk.Palette$Factory").getMethod("create", Integer.TYPE, Class.forName("net.minecraft.core.IdMap"), Class.forName("net.minecraft.world.level.chunk.PaletteResize"), List.class);
                        mPalCreate263 = false;
                    }
                    factorySingleton = method4.invoke(cfgSingleton, new Object[0]);
                    Object object10 = objectArray[1] != null ? objectArray[1] : objectArray[2];
                    mGetAndSetUnch.invoke(obj, 0, 0, 0, object10);
                    Object object11 = fPalData.get(obj);
                    cfgLinear = method3.invoke(object11, new Object[0]);
                    factoryLinear = method4.invoke(cfgLinear, new Object[0]);
                    linearBits = (Integer)method5.invoke(cfgLinear, new Object[0]);
                    Object object12 = null;
                    try {
                        method = object8.getClass().getMethod("byId", Integer.TYPE);
                        for (int i = 0; i < 17; ++i) {
                            Object object13 = object3 = i == 0 ? object7 : method.invoke(object8, i);
                            if (object3 == null) continue;
                            mGetAndSetUnch.invoke(obj, i & 0xF, i >> 4 & 0xF, 0, object3);
                        }
                        object12 = fPalData.get(obj);
                    }
                    catch (Throwable throwable) {
                        object12 = null;
                    }
                    if (object12 != null) {
                        cfgGlobal = method3.invoke(object12, new Object[0]);
                        method = cfgGlobal.getClass().getMethod("bits", new Class[0]);
                        method.setAccessible(true);
                        globalBits = (Integer)method.invoke(cfgGlobal, new Object[0]);
                        Method method6 = object12.getClass().getMethod("palette", new Class[0]);
                        method6.setAccessible(true);
                        globalPaletteObj = method6.invoke(object12, new Object[0]);
                        object3 = object8.getClass().getMethod("getId", Object.class);
                        airGlobalId = (Integer)((Method)object3).invoke(object8, object7);
                    } else {
                        cfgGlobal = null;
                        globalPaletteObj = null;
                        globalBits = 0;
                        airGlobalId = 0;
                    }
                    ctorSimpleBit = Class.forName("net.minecraft.util.SimpleBitStorage").getConstructor(Integer.TYPE, Integer.TYPE, long[].class);
                    ctorZeroBit = Class.forName("net.minecraft.util.ZeroBitStorage").getConstructor(Integer.TYPE);
                    palIdxScratch = new int[objectArray.length];
                    int n2 = materialArray.length;
                    matAir = new boolean[n2];
                    matTicking = new boolean[n2];
                    matFluidTicking = new boolean[n2];
                    matSpecial = new boolean[n2];
                    globalIdById = new int[n2];
                    Class<?> clazz14 = Class.forName("net.minecraft.world.level.block.state.BlockState");
                    object3 = clazz14.getMethod("isAir", new Class[0]);
                    Method method7 = clazz14.getMethod("isRandomlyTicking", new Class[0]);
                    Method method8 = clazz14.getMethod("getFluidState", new Class[0]);
                    Class<?> clazz15 = Class.forName("net.minecraft.world.level.material.FluidState");
                    Method method9 = clazz15.getMethod("isRandomlyTicking", new Class[0]);
                    Method method10 = clazz15.getMethod("isEmpty", new Class[0]);
                    for (int i = 0; i < n2; ++i) {
                        object2 = objectArray[i];
                        if (object2 == null) {
                            CrusstyChunkGenerator.matAir[i] = true;
                            continue;
                        }
                        CrusstyChunkGenerator.matAir[i] = (Boolean)((Method)object3).invoke(object2, new Object[0]);
                        CrusstyChunkGenerator.matTicking[i] = (Boolean)method7.invoke(object2, new Object[0]);
                        Object object14 = method8.invoke(object2, new Object[0]);
                        CrusstyChunkGenerator.matFluidTicking[i] = (Boolean)method9.invoke(object14, new Object[0]) != false && (Boolean)method10.invoke(object14, new Object[0]) == false;
                        CrusstyChunkGenerator.matSpecial[i] = (Boolean)mSpecialPred.invoke(null, object2);
                    }
                    if (cfgGlobal != null) {
                        Method method11 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null).getClass().getMethod("getId", Object.class);
                        object2 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);
                        for (int i = 0; i < n2; ++i) {
                            Object object15 = objectArray[i];
                            CrusstyChunkGenerator.globalIdById[i] = object15 == null ? airGlobalId : (Integer)method11.invoke(object2, object15);
                        }
                    }
                    bulkReady = true;
                    bulkFailReason = null;
                    boolean bl = carveSwapOk = bulkReady && fPalData != null && mhPalDataSet != null && ctorData != null && cfgSingleton != null && factorySingleton != null && mPalCreate != null && ctorZeroBit != null && mhNonEmptySet != null && mhTickingBlockSet != null && mhTickingFluidSet != null && mhSpecialSet != null && mhTickingListGet != null && mTickingAdd != null && mTickingListClear != null && mhBulkStatesGet != null && bulkFieldStates != null && sectionStatesById != null && matTicking != null && matFluidTicking != null && matSpecial != null;
                    if (!carveSwapOk) {
                        LOG.warning("carve uniform-swap machinery incomplete \u2014 carver apply keeps the per-op path");
                    }
                }
                catch (Throwable throwable) {
                    bulkBroken = true;
                    bulkFailReason = throwable.getClass().getSimpleName() + ": " + throwable.getMessage() + (String)(throwable.getCause() != null ? " / cause " + String.valueOf(throwable.getCause()) : "");
                    LOG.warning("bulk section layout unavailable, using per-block path: " + String.valueOf(throwable));
                }
                return bulkReady;
            }
            return bulkReady;
        }
    }

    static boolean carveSwapReady() {
        return carveSwapOk && !carveSwapBroken && "1".equals(System.getenv("CRUS_CARVER_FOLD"));
    }

    static boolean carveSwapUniform(Object object, short s) {
        try {
            Object object2;
            Object object3 = object2 = s != 0 ? sectionStatesById[s] : airState;
            if (object2 != null && !bulkBroken) {
                Object object4 = CrusstyChunkGenerator.hGet(mhBulkStatesGet, bulkFieldStates, object);
                if (object4 == null) {
                    return false;
                }
                Object object5 = mPalCreate263 ? mPalCreate.invoke(factorySingleton, singletonBits, List.of(object2)) : mPalCreate.invoke(factorySingleton, singletonBits, bulkRegistryObj, object4, List.of(object2));
                Object obj = ctorZeroBit.newInstance(4096);
                Object obj2 = ctorData.newInstance(cfgSingleton, obj, object5);
                CrusstyChunkGenerator.hSet(mhPalDataSet, fPalData, object4, obj2);
                short s2 = (short)(s != 0 ? 4096 : 0);
                short s3 = (short)(s != 0 && matTicking[s] ? 4096 : 0);
                short s4 = (short)(s != 0 && matFluidTicking[s] ? 4096 : 0);
                short s5 = (short)(s != 0 && matSpecial[s] ? 4096 : 0);
                CrusstyChunkGenerator.hSetShort(mhNonEmptySet, fNonEmpty, object, s2);
                CrusstyChunkGenerator.hSetShort(mhTickingBlockSet, fTickingBlock, object, s3);
                CrusstyChunkGenerator.hSetShort(mhTickingFluidSet, fTickingFluid, object, s4);
                CrusstyChunkGenerator.hSetShort(mhSpecialSet, fSpecial, object, s5);
                Object object6 = CrusstyChunkGenerator.hGet(mhTickingListGet, fTickingList, object);
                if (mTickingListClear != null) {
                    mTickingListClear.invoke(object6, new Object[0]);
                }
                if (s3 > 0) {
                    for (int i = 0; i < 4096; ++i) {
                        mTickingAdd.invoke(object6, (short)i);
                    }
                }
                return true;
            }
            return false;
        }
        catch (Throwable throwable) {
            if (!carveSwapBroken) {
                carveSwapBroken = true;
                LOG.warning("carve uniform swap failed once \u2014 lane disabled: " + String.valueOf(throwable));
            }
            return false;
        }
    }

    private static Class<?> chunkDataClass() {
        Class<?> clazz = cachedChunkDataClass;
        if (clazz == null) {
            throw new IllegalStateException("no runtime chunk-data class yet");
        }
        return clazz;
    }

    private static void layoutBulk(ChunkGenerator.ChunkData chunkData, int n, int n2, short[] sArray, Material[] materialArray) {
        long l = System.nanoTime();
        Object[] objectArray = new Object[valuesScratch.length];
        try {
            Object object = mGetHandle.invoke((Object)chunkData, new Object[0]);
            Object[] objectArray2 = (Object[])mGetSectionsAcc.invoke(object, new Object[0]);
            if (objectArray2 == null || objectArray2.length == 0) {
                GenStats.BULK_BROKEN_COUNT.incrementAndGet();
                CrusstyChunkGenerator.layoutV1(chunkData, n, n2, sArray, materialArray);
                return;
            }
            Object object2 = bulkRegistryObj;
            if (object2 == null) {
                GenStats.BULK_BROKEN_COUNT.incrementAndGet();
                CrusstyChunkGenerator.layoutV1(chunkData, n, n2, sArray, materialArray);
                return;
            }
            GenStats.LAY_SETUP_TOTAL.addAndGet(System.nanoTime() - l);
            long l2 = System.nanoTime();
            Object[] objectArray3 = sectionStatesById;
            int[] nArray = new int[objectArray3 != null ? objectArray3.length : 1];
            int n3 = 0;
            for (int i = 0; i < objectArray2.length; ++i) {
                int n4;
                int n5;
                int n6;
                int n7;
                int n8;
                int n9;
                block50: {
                    int n10;
                    int n11;
                    int n12;
                    int n13;
                    int n14;
                    int n15;
                    long l3;
                    int n16;
                    Object object3;
                    Object object4;
                    block49: {
                        object4 = objectArray2[i];
                        short s = sArray[n3];
                        boolean bl = s != 0;
                        n9 = n3;
                        for (n8 = 1; n8 < 4096; ++n8) {
                            if (sArray[n9 + n8] == 0) continue;
                            bl = true;
                            break;
                        }
                        n3 += 4096;
                        if (!bl) {
                            GenStats.BULK_AIR.incrementAndGet();
                            continue;
                        }
                        if (object4 == null) break block50;
                        object3 = CrusstyChunkGenerator.hGet(mhBulkStatesGet, bulkFieldStates, object4);
                        n7 = 0;
                        n6 = 0;
                        n5 = 0;
                        n4 = 0;
                        n16 = 0;
                        l3 = System.nanoTime();
                        n15 = 0;
                        try {
                            ArrayList<Object> arrayList;
                            Object object5;
                            Object var35_46;
                            Object object6;
                            block53: {
                                int n17;
                                int n18;
                                Object object7;
                                block51: {
                                    int n19;
                                    block52: {
                                        int n20;
                                        int n21;
                                        if (swapFail == null && !swapProbed) {
                                            swapProbed = true;
                                        }
                                        object7 = bulkRegistryObj;
                                        n14 = 1;
                                        int[] nArray2 = new int[16];
                                        n13 = 0;
                                        n12 = 0;
                                        for (n21 = 0; n21 < 4096 && n12 == 0; ++n21) {
                                            n20 = sArray[n9 + n21];
                                            if (n20 == 0 || objectArray3[n20] == null || nArray[n20] != 0) continue;
                                            if (n14 >= 16) {
                                                n12 = 1;
                                                break;
                                            }
                                            objectArray[n14] = objectArray3[n20];
                                            nArray[n20] = n14++;
                                            nArray2[n13++] = n20;
                                        }
                                        if (n12 != 0) {
                                            if (cfgGlobal != null) {
                                                try {
                                                    n21 = globalBits;
                                                    n20 = 64 / n21;
                                                    object6 = new long[(4096 + n20 - 1) / n20];
                                                    long l4 = n21 >= 64 ? -1L : (1L << n21) - 1L;
                                                    for (int j = 0; j < 4096; ++j) {
                                                        short s2 = sArray[n9 + j];
                                                        if (s2 != 0 && objectArray3[s2] != null) {
                                                            n18 = globalIdById[s2];
                                                            ++n6;
                                                            if (matTicking[s2]) {
                                                                ++n5;
                                                            }
                                                            if (matFluidTicking[s2]) {
                                                                ++n4;
                                                            }
                                                            if (matSpecial[s2]) {
                                                                ++n16;
                                                            }
                                                        } else {
                                                            n18 = airGlobalId;
                                                        }
                                                        object6[j / n20] = object6[j / n20] | ((long)n18 & l4) << j % n20 * n21;
                                                    }
                                                    Object obj = ctorSimpleBit.newInstance(n21, 4096, object6);
                                                    Object obj2 = ctorData.newInstance(cfgGlobal, obj, globalPaletteObj);
                                                    CrusstyChunkGenerator.hSet(mhPalDataSet, fPalData, object3, obj2);
                                                    n7 = 1;
                                                    n15 = 3;
                                                }
                                                finally {
                                                    int n22 = 0;
                                                }
                                            }
                                        }
                                        var35_46 = null;
                                        object5 = null;
                                        object6 = null;
                                        if (n14 != 1) break block51;
                                        ArrayList<Object> arrayList2 = arrayList = sArray[n9] != 0 ? objectArray3[sArray[n9] & 0xFFFF] : airState;
                                        if (arrayList == null) break block52;
                                        object6 = cfgSingleton;
                                        object5 = mPalCreate263 ? mPalCreate.invoke(factorySingleton, singletonBits, List.of(arrayList)) : mPalCreate.invoke(factorySingleton, singletonBits, object7, object3, List.of(arrayList));
                                        var35_46 = ctorZeroBit.newInstance(4096);
                                        n7 = 1;
                                        n15 = 1;
                                        n19 = sArray[n9];
                                        n6 = 4096;
                                        if (n19 == 0) break block53;
                                        if (matTicking[n19]) {
                                            n5 = 4096;
                                        }
                                        if (matFluidTicking[n19]) {
                                            n4 = 4096;
                                        }
                                        if (!matSpecial[n19]) break block53;
                                        n16 = 4096;
                                        break block53;
                                    }
                                    for (n19 = 0; n19 < n13; ++n19) {
                                        nArray[nArray2[n19]] = 0;
                                    }
                                    n7 = 0;
                                    break block53;
                                }
                                object6 = cfgLinear;
                                arrayList = new ArrayList<Object>(n14);
                                arrayList.add(airState);
                                for (int j = 1; j < n14; ++j) {
                                    arrayList.add(objectArray[j]);
                                }
                                object5 = mPalCreate263 ? mPalCreate.invoke(factoryLinear, linearBits, arrayList) : mPalCreate.invoke(factoryLinear, linearBits, object7, object3, arrayList);
                                long[] lArray = new long[256];
                                for (n17 = 0; n17 < 4096; ++n17) {
                                    short s3 = sArray[n9 + n17];
                                    int n23 = n18 = s3 != 0 && sectionStatesById[s3] != null ? nArray[s3] : 0;
                                    if (n18 == 0) continue;
                                    int n24 = n17 >> 4;
                                    int n25 = (n17 & 0xF) << 2;
                                    int n26 = n24;
                                    lArray[n26] = lArray[n26] | (long)n18 << n25;
                                    ++n6;
                                    if (matTicking[s3]) {
                                        ++n5;
                                    }
                                    if (matFluidTicking[s3]) {
                                        ++n4;
                                    }
                                    if (!matSpecial[s3]) continue;
                                    ++n16;
                                }
                                var35_46 = ctorSimpleBit.newInstance(4, 4096, lArray);
                                n7 = 1;
                                n15 = 2;
                                for (n17 = 0; n17 < n13; ++n17) {
                                    nArray[nArray2[n17]] = 0;
                                }
                            }
                            if (n7 != 0) {
                                arrayList = ctorData.newInstance(object6, var35_46, object5);
                                CrusstyChunkGenerator.hSet(mhPalDataSet, fPalData, object3, arrayList);
                            }
                        }
                        catch (Throwable throwable) {
                            n7 = 0;
                            if (swapFail != null) break block49;
                            StackTraceElement stackTraceElement = throwable.getStackTrace().length > 0 ? throwable.getStackTrace()[0] : null;
                            swapFail = throwable.getClass().getSimpleName() + (String)(throwable.getMessage() != null ? ": " + throwable.getMessage() : "") + " @ " + (stackTraceElement != null ? stackTraceElement.toString() : "?");
                        }
                    }
                    GenStats.LAY_PATH_NS[n15].addAndGet(System.nanoTime() - l3);
                    if (n7 == 0) {
                        n15 = 4;
                    }
                    GenStats.LAY_PATH_COUNT[n15].incrementAndGet();
                    if (n7 != 0) {
                        n11 = n6;
                        n14 = n5;
                        n10 = n4;
                        n13 = n16;
                    } else {
                        n11 = 0;
                        n14 = 0;
                        n10 = 0;
                        n13 = 0;
                        for (n12 = 0; n12 < 4096; ++n12) {
                            Object object8;
                            short s = sArray[n9 + n12];
                            if (s == 0) continue;
                            Object object9 = object8 = s > 0 && (s & 0xFFFF) < objectArray3.length ? objectArray3[s & 0xFFFF] : null;
                            if (object8 == null) continue;
                            mGetAndSetUnch.invoke(object3, n12 & 0xF, n12 >> 8, n12 >> 4 & 0xF, object8);
                            ++n11;
                            if (s < matTicking.length && matTicking[s]) {
                                ++n14;
                            }
                            if (s < matFluidTicking.length && matFluidTicking[s]) {
                                ++n10;
                            }
                            if (s >= matSpecial.length || !matSpecial[s]) continue;
                            ++n13;
                        }
                    }
                    CrusstyChunkGenerator.hSetShort(mhNonEmptySet, fNonEmpty, object4, (short)n11);
                    CrusstyChunkGenerator.hSetShort(mhTickingBlockSet, fTickingBlock, object4, (short)n14);
                    CrusstyChunkGenerator.hSetShort(mhTickingFluidSet, fTickingFluid, object4, (short)n10);
                    CrusstyChunkGenerator.hSetShort(mhSpecialSet, fSpecial, object4, (short)n13);
                    if (n14 > 0) {
                        Object object10 = CrusstyChunkGenerator.hGet(mhTickingListGet, fTickingList, object4);
                        for (int j = 0; j < 4096; ++j) {
                            short s = sArray[n9 + j];
                            if (s == 0 || !matTicking[s]) continue;
                            mTickingAdd.invoke(object10, (short)j);
                        }
                    }
                    if (n15 == 1) {
                        GenStats.BULK_FILLED.incrementAndGet();
                        continue;
                    }
                    if (n15 == 4) {
                        if (CrusstyChunkGenerator.uniform2(sArray, n9)) {
                            GenStats.BULK_FILLED.incrementAndGet();
                            continue;
                        }
                        GenStats.BULK_MIXED.incrementAndGet();
                        continue;
                    }
                    GenStats.BULK_MIXED.incrementAndGet();
                    continue;
                }
                n8 = i * 16;
                for (n7 = 0; n7 < 16; ++n7) {
                    for (n6 = 0; n6 < 16; ++n6) {
                        for (n5 = 0; n5 < 16; ++n5) {
                            Material material;
                            n4 = sArray[n9 + (n7 << 8) + (n6 << 4) + n5];
                            if (n4 == 0) continue;
                            if (n4 < materialArray.length) {
                                material = materialArray[n4];
                                if (material == null) continue;
                                chunkData.setBlock(n5, n8 + n7 + n, n6, material);
                                continue;
                            }
                            BlockData blockData = material = bdataById != null && n4 < bdataById.length ? bdataById[n4] : null;
                            if (material == null) continue;
                            chunkData.setRegion(n5, n8 + n7 + n, n6, n5, n8 + n7 + n, n6, (BlockData)material);
                        }
                    }
                }
            }
            GenStats.LAY_SEC_TOTAL.addAndGet(System.nanoTime() - l2);
            long l5 = System.nanoTime();
            CrusstyChunkGenerator.rebuildHeightmaps(object, sArray, n);
            GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - l5);
            String string = null;
            if (CrusstyChunkGenerator.shouldSelfVerify()) {
                long l6 = System.nanoTime();
                string = CrusstyChunkGenerator.verifyChunk(chunkData, n, n2, sArray);
                GenStats.LAY_VER_TOTAL.addAndGet(System.nanoTime() - l6);
            }
            if (string != null) {
                bulkBroken = true;
                bulkFailReason = "verify " + string;
                LOG.warning("bulk layout self-check failed, repairing chunk via v1: " + string);
                CrusstyChunkGenerator.layoutFull(chunkData, n, n2, sArray, materialArray);
                return;
            }
        }
        catch (Throwable throwable) {
            bulkBroken = true;
            bulkFailReason = "runtime " + throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
            LOG.warning("bulk layout failed once, disabling: " + String.valueOf(throwable));
            LOG.log(Level.WARNING, "bulk layout AIOOBE stack:", throwable);
            CrusstyChunkGenerator.layoutV1(chunkData, n, n2, sArray, materialArray);
        }
    }

    private static boolean uniform2(short[] sArray, int n) {
        short s = sArray[n];
        for (int i = 1; i < 4096; ++i) {
            if (sArray[n + i] == s) continue;
            return false;
        }
        return true;
    }

    private static MethodHandle unreflectGet(Field field) {
        try {
            field.setAccessible(true);
            return MethodHandles.lookup().unreflectGetter(field);
        }
        catch (Throwable throwable) {
            try {
                return MethodHandles.privateLookupIn(field.getDeclaringClass(), MethodHandles.lookup()).unreflectGetter(field);
            }
            catch (Throwable throwable2) {
                LOG.warning("[reflect] getter handle unavailable for " + field.getDeclaringClass().getSimpleName() + "." + field.getName() + " \u2014 bare=" + throwable.getClass().getSimpleName() + " deep=" + throwable2.getClass().getSimpleName());
                return null;
            }
        }
    }

    private static MethodHandle unreflectSet(Field field) {
        try {
            field.setAccessible(true);
            return MethodHandles.lookup().unreflectSetter(field);
        }
        catch (Throwable throwable) {
            try {
                return MethodHandles.privateLookupIn(field.getDeclaringClass(), MethodHandles.lookup()).unreflectSetter(field);
            }
            catch (Throwable throwable2) {
                LOG.warning("[reflect] setter handle unavailable for " + field.getDeclaringClass().getSimpleName() + "." + field.getName() + " \u2014 bare=" + throwable.getClass().getSimpleName() + " deep=" + throwable2.getClass().getSimpleName());
                return null;
            }
        }
    }

    private static Object hGet(MethodHandle methodHandle, Field field, Object object) throws Throwable {
        if (methodHandle != null) {
            return methodHandle.invoke(object);
        }
        MethodHandle methodHandle2 = HGET_REPAIR.get(field);
        if (methodHandle2 == null && !HGET_REPAIR_FAILED.contains(field)) {
            methodHandle2 = CrusstyChunkGenerator.repairGetter(field);
            if (methodHandle2 != null) {
                HGET_REPAIR.put(field, methodHandle2);
                LOG.warning("[reflect] hGet self-heal OK for " + field.getDeclaringClass().getSimpleName() + "." + field.getName() + " \u2014 direct getter cached for JVM lifetime");
            } else {
                HGET_REPAIR_FAILED.add(field);
                LOG.warning("[reflect] hGet self-heal FAILED for " + field.getDeclaringClass().getSimpleName() + "." + field.getName() + " \u2014 setAccessible+unreflect and Unsafe both rejected, staying on Field.get");
            }
        }
        return methodHandle2 != null ? methodHandle2.invoke(object) : field.get(object);
    }

    private static void hSet(MethodHandle methodHandle, Field field, Object object, Object object2) throws Throwable {
        if (methodHandle != null) {
            methodHandle.invoke(object, object2);
        } else {
            field.set(object, object2);
        }
    }

    private static void hSetShort(MethodHandle methodHandle, Field field, Object object, short s) throws Throwable {
        if (methodHandle != null) {
            methodHandle.invoke(object, s);
        } else {
            field.setShort(object, s);
        }
    }

    private static boolean shouldSelfVerify() {
        long l = CHUNKS_SEEN.getAndIncrement();
        return l < 256L || l % 64L == 0L;
    }

    /*
     * WARNING - void declaration
     */
    private static void rebuildHeightmaps(Object object2, short[] sArray, int n) throws Throwable {
        Object object3;
        Object object4;
        Object object5 = CrusstyChunkGenerator.hGet(mhChunkHmapsGet, fChunkHeightmaps, object2);
        ArrayList arrayList = new ArrayList();
        ArrayList arrayList2 = new ArrayList();
        ArrayList<long[]> arrayList3 = new ArrayList<long[]>();
        ArrayList<boolean[]> arrayList4 = new ArrayList<boolean[]>();
        for (Map.Entry object6 : ((Map)object5).entrySet()) {
            object4 = object6.getKey();
            object3 = object6.getValue();
            Predicate j = (Predicate)CrusstyChunkGenerator.hGet(mhIsOpaqueGet, fIsOpaque, object3);
            boolean[] blArray = opaqueCache.computeIfAbsent(object4, object -> {
                boolean[] blArray = new boolean[sectionStatesById.length];
                for (int i = 0; i < blArray.length; ++i) {
                    try {
                        blArray[i] = sectionStatesById[i] != null && predicate.test(sectionStatesById[i]);
                        continue;
                    }
                    catch (Throwable throwable) {
                        blArray[i] = false;
                    }
                }
                return blArray;
            });
            arrayList.add(object4);
            arrayList2.add(object3);
            long[] lArray = (long[])mGetRawData.invoke(object3, new Object[0]);
            arrayList3.add(new long[lArray == null ? 36 : lArray.length]);
            arrayList4.add(blArray);
        }
        int n2 = arrayList.size();
        if (n2 != 0) {
            void var9_15;
            if (n2 <= 8) {
                byte[] i = new byte[sectionStatesById.length];
                for (int j = 0; j < n2; ++j) {
                    object3 = (boolean[])arrayList4.get(j);
                    for (int k = 0; k < i.length; ++k) {
                        if (object3[k] == false) continue;
                        int n3 = k;
                        i[n3] = (byte)(i[n3] | (byte)(1 << j));
                    }
                }
                object4 = new int[n2];
                for (int j = 0; j < 16; ++j) {
                    for (int k = 0; k < 16; ++k) {
                        int s;
                        int n4 = (k << 4) + j;
                        int n5 = 0;
                        var15_30 = n2;
                        for (s = 383; s >= 0 && var15_30 > 0; --s) {
                            short s2 = sArray[(s << 8) + n4];
                            if (s2 == 0) continue;
                            var18_37 = i[s2] & ~n5 & 0xFF;
                            while (var18_37 != 0) {
                                var19_38 = Integer.numberOfTrailingZeros(var18_37);
                                var18_37 &= var18_37 - 1;
                                object4[var19_38] = s + 1;
                                n5 |= 1 << var19_38;
                                --var15_30;
                            }
                        }
                        s = j * 16 + k;
                        long l = (long)s * 9L;
                        var19_38 = (int)(l >> 6);
                        int n6 = (int)(l & 0x3FL);
                        for (int i2 = 0; i2 < n2; ++i2) {
                            long l2 = (long)object4[i2];
                            long[] lArray = (long[])arrayList3.get(i2);
                            int n7 = var19_38;
                            lArray[n7] = lArray[n7] | l2 << n6;
                            if (n6 + 9 <= 64) continue;
                            lArray[var19_38 + 1] = lArray[var19_38 + 1] | l2 >>> 64 - n6;
                        }
                    }
                }
            } else {
                void var9_13;
                boolean i = false;
                while (var9_13 < n2) {
                    object4 = (boolean[])arrayList4.get((int)var9_13);
                    object3 = (long[])arrayList3.get((int)var9_13);
                    for (int j = 0; j < 16; ++j) {
                        for (int k = 0; k < 16; ++k) {
                            int n8 = 0;
                            for (var15_30 = 383; var15_30 >= 0; --var15_30) {
                                short s = sArray[(var15_30 << 8) + (k << 4) + j];
                                if (s == 0 || object4[s] == false) continue;
                                n8 = var15_30 + 1;
                                break;
                            }
                            var15_30 = j * 16 + k;
                            long l = (long)var15_30 * 9L;
                            var18_37 = (int)(l >> 6);
                            var19_38 = (int)(l & 0x3FL);
                            Object object6 = object3;
                            int n9 = var18_37;
                            object6[n9] = object6[n9] | (long)n8 << var19_38;
                            if (var19_38 + 9 <= 64) continue;
                            object3[var18_37 + 1] = object3[var18_37 + 1] | (long)n8 >>> 64 - var19_38;
                        }
                    }
                    ++var9_13;
                }
            }
            boolean bl = false;
            while (var9_15 < n2) {
                mSetRawData.invoke(arrayList2.get((int)var9_15), object2, arrayList.get((int)var9_15), arrayList3.get((int)var9_15));
                ++var9_15;
            }
        }
    }

    private static String verifyChunk(ChunkGenerator.ChunkData chunkData, int n, int n2, short[] sArray) {
        Material[] materialArray = GenStats.MATERIALS;
        Random random = new Random(12648430L);
        for (int i = 0; i < 64; ++i) {
            BlockData blockData;
            Material material;
            int n3 = random.nextInt(98304);
            int n4 = n3 >> 8;
            int n5 = n3 >> 4 & 0xF;
            int n6 = n3 & 0xF;
            short s = sArray[n3];
            if (s >= materialArray.length) {
                material = bdataById != null && s < bdataById.length ? bdataById[s] : null;
                blockData = chunkData.getBlockData(n6, n4 + n, n5);
                if (material != null && material.equals((Object)blockData)) continue;
                return "want=" + String.valueOf(material) + " got=" + String.valueOf(blockData) + " at x=" + n6 + " y=" + (n4 + n) + " z=" + n5 + " outIdx=" + n3;
            }
            material = s == 0 ? Material.AIR : materialArray[s];
            if (material == (blockData = chunkData.getType(n6, n4 + n, n5))) continue;
            return "want=" + String.valueOf(material) + " got=" + String.valueOf(blockData) + " at x=" + n6 + " y=" + (n4 + n) + " z=" + n5 + " outIdx=" + n3;
        }
        return null;
    }

    private static PackScratch tryBuildPackTables(ChunkGenerator.ChunkData chunkData) {
        PackScratch packScratch = PACK_SCRATCH.get();
        try {
            if (CrusstyChunkGenerator.buildPackTables(chunkData, packScratch) != 0) {
                ++packSkipCount;
                if (!packSkipLogged) {
                    packSkipLogged = true;
                    LOG.warning("[pack] lane skipped: bulkReady=" + bulkReady + " bulkBroken=" + bulkBroken + " reason=" + bulkFailReason + " (skips will be counted, first log only)");
                }
                return null;
            }
            return packScratch;
        }
        catch (Throwable throwable) {
            ++packSkipCount;
            if (!packSkipLogged) {
                packSkipLogged = true;
                LOG.warning("[pack] lane skipped (throw): " + String.valueOf(throwable));
            }
            return null;
        }
    }

    private static int buildPackTables(ChunkGenerator.ChunkData chunkData, PackScratch packScratch) throws Throwable {
        if (!bulkReady || bulkBroken) {
            return 1;
        }
        Object[] objectArray = sectionStatesById;
        boolean[] blArray = matTicking;
        boolean[] blArray2 = matFluidTicking;
        boolean[] blArray3 = matSpecial;
        int[] nArray = globalIdById;
        if (objectArray == null || blArray == null || blArray2 == null || blArray3 == null || nArray == null || airState == null) {
            return 1;
        }
        int n = objectArray.length;
        if (packScratch.known.length < n) {
            packScratch.known = new byte[n];
            packScratch.opaque = new byte[n];
            packScratch.matTickingB = new byte[n];
            packScratch.matFluidTickingB = new byte[n];
            packScratch.matSpecialB = new byte[n];
        } else {
            Arrays.fill(packScratch.known, 0, n, (byte)0);
            Arrays.fill(packScratch.opaque, 0, n, (byte)0);
            Arrays.fill(packScratch.matTickingB, 0, n, (byte)0);
            Arrays.fill(packScratch.matFluidTickingB, 0, n, (byte)0);
            Arrays.fill(packScratch.matSpecialB, 0, n, (byte)0);
        }
        for (int i = 0; i < n; ++i) {
            packScratch.known[i] = objectArray[i] != null ? (byte)1 : 0;
            packScratch.matTickingB[i] = (byte)(i < blArray.length && blArray[i] ? 1 : 0);
            packScratch.matFluidTickingB[i] = (byte)(i < blArray2.length && blArray2[i] ? 1 : 0);
            packScratch.matSpecialB[i] = (byte)(i < blArray3.length && blArray3[i] ? 1 : 0);
        }
        packScratch.globalId = nArray;
        packScratch.globalBits = globalBits;
        Object object = mGetHandle.invoke((Object)chunkData, new Object[0]);
        Object object3 = CrusstyChunkGenerator.hGet(mhChunkHmapsGet, fChunkHeightmaps, object);
        if (!(object3 instanceof Map)) {
            return 1;
        }
        int n2 = 0;
        for (Map.Entry entry : ((Map)object3).entrySet()) {
            if (n2 >= 8) {
                return 1;
            }
            Object k = entry.getKey();
            Object v = entry.getValue();
            if (v == null) {
                return 1;
            }
            boolean[] blArray4 = opaqueCache.computeIfAbsent(k, object2 -> {
                try {
                    Predicate predicate = (Predicate)CrusstyChunkGenerator.hGet(mhIsOpaqueGet, fIsOpaque, v);
                    boolean[] blArray = new boolean[n];
                    for (int i = 0; i < n; ++i) {
                        try {
                            blArray[i] = objectArray[i] != null && predicate.test(objectArray[i]);
                            continue;
                        }
                        catch (Throwable throwable) {
                            blArray[i] = false;
                        }
                    }
                    return blArray;
                }
                catch (Throwable throwable) {
                    return new boolean[n];
                }
            });
            byte by = (byte)(1 << n2);
            for (int i = 0; i < n; ++i) {
                if (i >= blArray4.length || !blArray4[i]) continue;
                int n3 = i;
                packScratch.opaque[n3] = (byte)(packScratch.opaque[n3] | by);
            }
            packScratch.hmapTypes[n2] = k;
            packScratch.hmapHms[n2] = v;
            ++n2;
        }
        packScratch.nHmap = n2;
        return 0;
    }

    private static Prebuilt tryPrebuild(short[] sArray) {
        if (!PREBUILT_ON || !bulkReady || bulkBroken) {
            return null;
        }
        if (mhTickingListSet == null || tickListCtor == null) {
            return null;
        }
        Object[] objectArray = sectionStatesById;
        boolean[] blArray = matTicking;
        boolean[] blArray2 = matFluidTicking;
        boolean[] blArray3 = matSpecial;
        int[] nArray = globalIdById;
        if (objectArray == null || blArray == null || blArray2 == null || blArray3 == null || nArray == null || airState == null) {
            return null;
        }
        try {
            Object object;
            int n;
            int n2;
            PackScratch packScratch = PACK_SCRATCH.get();
            int n3 = objectArray.length;
            if (packScratch.known.length < n3) {
                packScratch.known = new byte[n3];
                packScratch.opaque = new byte[n3];
                packScratch.matTickingB = new byte[n3];
                packScratch.matFluidTickingB = new byte[n3];
                packScratch.matSpecialB = new byte[n3];
            } else {
                Arrays.fill(packScratch.known, 0, n3, (byte)0);
                Arrays.fill(packScratch.opaque, 0, n3, (byte)0);
                Arrays.fill(packScratch.matTickingB, 0, n3, (byte)0);
                Arrays.fill(packScratch.matFluidTickingB, 0, n3, (byte)0);
                Arrays.fill(packScratch.matSpecialB, 0, n3, (byte)0);
            }
            for (n2 = 0; n2 < n3; ++n2) {
                packScratch.known[n2] = objectArray[n2] != null ? (byte)1 : 0;
                packScratch.matTickingB[n2] = (byte)(n2 < blArray.length && blArray[n2] ? 1 : 0);
                packScratch.matFluidTickingB[n2] = (byte)(n2 < blArray2.length && blArray2[n2] ? 1 : 0);
                packScratch.matSpecialB[n2] = (byte)(n2 < blArray3.length && blArray3[n2] ? 1 : 0);
            }
            packScratch.known[0] = 0;
            packScratch.globalId = nArray;
            packScratch.globalBits = globalBits;
            n2 = 0;
            int n4 = 0;
            for (Map.Entry<Object, boolean[]> entry : opaqueCache.entrySet()) {
                if (n2 >= 8) break;
                boolean[] blArray4 = entry.getValue();
                if (blArray4 == null || blArray4.length < n3) continue;
                for (n = 0; n < n3; ++n) {
                    if (!blArray4[n]) continue;
                    int n5 = n;
                    packScratch.opaque[n5] = (byte)(packScratch.opaque[n5] | (byte)(1 << n2));
                }
                packScratch.hmapTypes[n2] = entry.getKey();
                packScratch.hmapHms[n2] = null;
                n4 = ++n2;
            }
            packScratch.nHmap = n4;
            if (ChunkGenNative.packSections(sArray, packScratch.globalBits, packScratch.globalId, packScratch.matTickingB, packScratch.matFluidTickingB, packScratch.matSpecialB, packScratch.known, packScratch.opaque, packScratch.hmapWords, packScratch.secMeta, packScratch.words, packScratch.palIds, packScratch.counters, packScratch.tickPos, packScratch.tickOff) != 0) {
                packScratch.nHmap = 0;
                return null;
            }
            if (!PREBUILT_DBG) {
                int n6;
                PREBUILT_DBG = true;
                object = new StringBuilder("[prebuilt-dbg] secMeta[0..16]:");
                for (n6 = 0; n6 < 16; ++n6) {
                    ((StringBuilder)object).append(' ').append(packScratch.secMeta[n6]);
                }
                ((StringBuilder)object).append(" counters[0..8]:");
                for (n6 = 0; n6 < 8; ++n6) {
                    ((StringBuilder)object).append(' ').append(packScratch.counters[n6]);
                }
                ((StringBuilder)object).append(" nHmap=").append(n4);
                LOG.warning(((StringBuilder)object).toString());
            }
            object = new Prebuilt(Arrays.copyOfRange(packScratch.hmapWords, 0, n4 * 36), Arrays.copyOfRange(packScratch.hmapTypes, 0, n4), n4);
            int n7 = 0;
            int n8 = 24;
            for (n = 0; n < n8; ++n) {
                int n9;
                int n10;
                Object object2;
                int n11 = packScratch.secMeta[n * 4];
                int n12 = packScratch.secMeta[n * 4 + 1];
                int n13 = packScratch.secMeta[n * 4 + 2];
                int n14 = packScratch.secMeta[n * 4 + 3];
                int n15 = packScratch.counters[n * 4];
                int n16 = packScratch.counters[n * 4 + 1];
                int n17 = packScratch.counters[n * 4 + 2];
                int n18 = packScratch.counters[n * 4 + 3];
                ((Prebuilt)object).mode[n] = (byte)(n11 == 0 ? 0 : n11);
                ((Prebuilt)object).nonEmpty[n] = (short)n15;
                ((Prebuilt)object).tickCnt[n] = (short)n16;
                ((Prebuilt)object).fluidCnt[n] = (short)n17;
                ((Prebuilt)object).specCnt[n] = (short)n18;
                if (n11 == 0) {
                    n7 += n13;
                    continue;
                }
                if (n11 == 3) {
                    object2 = ctorSimpleBit.newInstance(packScratch.globalBits, 4096, Arrays.copyOfRange(packScratch.words, n7, n7 + n13));
                    ((Prebuilt)object).palData[n] = ctorData.newInstance(cfgGlobal, object2, globalPaletteObj);
                } else if (n11 == 2) {
                    object2 = new Object[n12 + 1];
                    object2[0] = airState;
                    n10 = airState == null ? 1 : 0;
                    for (n9 = 0; n9 < n12; ++n9) {
                        Object object3;
                        int n19 = packScratch.palIds[n * 16 + n9];
                        object2[n9 + 1] = object3 = n19 >= 0 && n19 < sectionStatesById.length ? sectionStatesById[n19] : null;
                        if (object3 != null) continue;
                        n10 = 1;
                    }
                    if (n10 == 0) {
                        Object object4;
                        Object object5 = object4 = mPalCreate263 ? mPalCreate.invoke(factoryLinear, linearBits, Arrays.asList(object2)) : null;
                        if (object4 == null) {
                            n10 = 1;
                        } else {
                            Object obj = ctorSimpleBit.newInstance(4, 4096, Arrays.copyOfRange(packScratch.words, n7, n7 + n13));
                            ((Prebuilt)object).palData[n] = ctorData.newInstance(cfgLinear, obj, object4);
                        }
                    }
                }
                if (((Prebuilt)object).palData[n] == null) {
                    ((Prebuilt)object).mode[n] = 4;
                }
                n7 += n13;
                if (n14 <= 0) continue;
                object2 = tickListCtor.newInstance(new Object[0]);
                n10 = packScratch.tickOff[n];
                for (n9 = 0; n9 < n14; ++n9) {
                    mTickingAdd.invoke(object2, packScratch.tickPos[n10 + n9]);
                }
                ((Prebuilt)object).tickList[n] = object2;
            }
            return object;
        }
        catch (Throwable throwable) {
            return null;
        }
    }

    private static void layoutPrebuilt(ChunkGenerator.ChunkData chunkData, int n, int n2, short[] sArray, Prebuilt prebuilt) {
        long l = System.nanoTime();
        try {
            Object object;
            int n3;
            int n4;
            Object object2 = mGetHandle.invoke((Object)chunkData, new Object[0]);
            Object[] objectArray = (Object[])mGetSectionsAcc.invoke(object2, new Object[0]);
            if (objectArray == null || objectArray.length == 0 || bulkRegistryObj == null) {
                CrusstyChunkGenerator.layoutV1(chunkData, n, n2, sArray, GenStats.MATERIALS);
                return;
            }
            GenStats.LAY_SETUP_TOTAL.addAndGet(System.nanoTime() - l);
            long l2 = System.nanoTime();
            int n5 = Math.min(objectArray.length, 24);
            for (int i = 0; i < n5; ++i) {
                Object object3;
                Object object4 = objectArray[i];
                byte by = prebuilt.mode[i];
                if (by == 0) {
                    GenStats.BULK_AIR.incrementAndGet();
                    continue;
                }
                if (object4 == null) continue;
                boolean bl = false;
                if (prebuilt.palData[i] != null && (object3 = CrusstyChunkGenerator.hGet(mhBulkStatesGet, bulkFieldStates, object4)) != null) {
                    CrusstyChunkGenerator.hSet(mhPalDataSet, fPalData, object3, prebuilt.palData[i]);
                    bl = true;
                }
                if (!bl) {
                    int n6 = i * 4096;
                    int n7 = 0;
                    n4 = 0;
                    int n8 = 0;
                    int n9 = 0;
                    try {
                        for (int j = 0; j < 4096; ++j) {
                            Object object5;
                            n3 = sArray[n6 + j];
                            if (n3 == 0) continue;
                            Object object6 = object5 = n3 > 0 && (n3 & 0xFFFF) < CrusstyChunkGenerator.ssbSnapLen() ? CrusstyChunkGenerator.ssbSnapAt(n3 & 0xFFFF) : null;
                            if (object5 == null) continue;
                            mGetAndSetUnch.invoke(object4, j & 0xF, j >> 8, j >> 4 & 0xF, object5);
                            ++n7;
                            if (n3 < matTicking.length && matTicking[n3]) {
                                ++n4;
                            }
                            if (n3 < matFluidTicking.length && matFluidTicking[n3]) {
                                ++n8;
                            }
                            if (n3 >= matSpecial.length || !matSpecial[n3]) continue;
                            ++n9;
                        }
                        bl = n7 > 0;
                    }
                    catch (Throwable throwable) {
                        bl = false;
                    }
                    if (bl) {
                        prebuilt.nonEmpty[i] = (short)n7;
                        prebuilt.tickCnt[i] = (short)n4;
                        prebuilt.fluidCnt[i] = (short)n8;
                        prebuilt.specCnt[i] = (short)n9;
                        prebuilt.tickList[i] = null;
                    }
                }
                CrusstyChunkGenerator.hSetShort(mhNonEmptySet, fNonEmpty, object4, prebuilt.nonEmpty[i]);
                CrusstyChunkGenerator.hSetShort(mhTickingBlockSet, fTickingBlock, object4, prebuilt.tickCnt[i]);
                CrusstyChunkGenerator.hSetShort(mhTickingFluidSet, fTickingFluid, object4, prebuilt.fluidCnt[i]);
                CrusstyChunkGenerator.hSetShort(mhSpecialSet, fSpecial, object4, prebuilt.specCnt[i]);
                if (prebuilt.tickList[i] != null) {
                    CrusstyChunkGenerator.hSet(mhTickingListSet, fTickingList, object4, prebuilt.tickList[i]);
                } else if (prebuilt.tickCnt[i] > 0) {
                    object3 = CrusstyChunkGenerator.hGet(mhTickingListGet, fTickingList, object4);
                }
                if (by == 1) {
                    GenStats.BULK_FILLED.incrementAndGet();
                    continue;
                }
                if (by == 4) {
                    GenStats.BULK_MIXED.incrementAndGet();
                    continue;
                }
                GenStats.BULK_MIXED.incrementAndGet();
            }
            GenStats.LAY_SEC_TOTAL.addAndGet(System.nanoTime() - l2);
            long l3 = System.nanoTime();
            if (prebuilt.nHmap > 0 && (object = CrusstyChunkGenerator.hGet(mhChunkHmapsGet, fChunkHeightmaps, object2)) instanceof Map) {
                Map map = (Map)object;
                for (int i = 0; i < prebuilt.nHmap; ++i) {
                    Object v = map.get(prebuilt.hmapTypes[i]);
                    if (v == null) continue;
                    mSetRawData.invoke(v, object2, prebuilt.hmapTypes[i], Arrays.copyOfRange(prebuilt.hmapWords, i * 36, (i + 1) * 36));
                }
            }
            if (PREBUILT_VERIFY) {
                long l4 = System.nanoTime();
                CrusstyChunkGenerator.rebuildHeightmaps(object2, sArray, n);
                GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - l4);
                Object object7 = CrusstyChunkGenerator.hGet(mhChunkHmapsGet, fChunkHeightmaps, object2);
                if (object7 instanceof Map) {
                    Map map = (Map)object7;
                    for (n4 = 0; n4 < prebuilt.nHmap; ++n4) {
                        Object v = map.get(prebuilt.hmapTypes[n4]);
                        if (v == null) continue;
                        long[] lArray = Arrays.copyOfRange(prebuilt.hmapWords, n4 * 36, (n4 + 1) * 36);
                        long[] lArray2 = (long[])mGetRawData.invoke(v, new Object[0]);
                        if (lArray2 == null || Arrays.equals(lArray, lArray2)) continue;
                        n3 = 0;
                        for (int i = 0; i < 36; ++i) {
                            if (lArray[i] == lArray2[i]) continue;
                            ++n3;
                        }
                        HMAP_MISMATCH.incrementAndGet();
                        if (HMAP_MISMATCH.get() > 6L) continue;
                        LOG.warning("PREBUILT-HMAP-MISMATCH type=" + String.valueOf(prebuilt.hmapTypes[n4]) + " badWords=" + n3 + "/36");
                    }
                }
            }
            GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - l3);
        }
        catch (Throwable throwable) {
            bulkBroken = true;
            bulkFailReason = "prebuilt " + String.valueOf(throwable);
            LOG.warning("prebuilt layout failed, repairing via bulk: " + String.valueOf(throwable));
            CrusstyChunkGenerator.layoutBulk(chunkData, n, n2, sArray, GenStats.MATERIALS);
        }
    }

    private static int ssbSnapLen() {
        Object[] objectArray = sectionStatesById;
        return objectArray == null ? 0 : objectArray.length;
    }

    private static Object ssbSnapAt(int n) {
        Object[] objectArray = sectionStatesById;
        return objectArray == null || n < 0 || n >= objectArray.length ? null : objectArray[n];
    }

    private static void layoutPack(ChunkGenerator.ChunkData chunkData, int n, int n2, short[] sArray, PackScratch packScratch) {
        long l = System.nanoTime();
        try {
            int n3;
            int n4;
            int n5;
            Object object = mGetHandle.invoke((Object)chunkData, new Object[0]);
            Object[] objectArray = (Object[])mGetSectionsAcc.invoke(object, new Object[0]);
            if (objectArray == null || objectArray.length == 0 || bulkRegistryObj == null) {
                CrusstyChunkGenerator.layoutV1(chunkData, n, n2, sArray, GenStats.MATERIALS);
                return;
            }
            GenStats.LAY_SETUP_TOTAL.addAndGet(System.nanoTime() - l);
            long l2 = System.nanoTime();
            int n6 = 0;
            int n7 = Math.min(objectArray.length, 24);
            for (int i = 0; i < n7; ++i) {
                int n8;
                Object object2 = objectArray[i];
                n5 = packScratch.secMeta[i * 4];
                n4 = packScratch.secMeta[i * 4 + 1];
                int n9 = packScratch.secMeta[i * 4 + 2];
                n3 = packScratch.secMeta[i * 4 + 3];
                int n10 = packScratch.counters[i * 4];
                int n11 = packScratch.counters[i * 4 + 1];
                int n12 = packScratch.counters[i * 4 + 2];
                int n13 = packScratch.counters[i * 4 + 3];
                if (n5 == 0) {
                    GenStats.BULK_AIR.incrementAndGet();
                    continue;
                }
                if (object2 == null) {
                    n6 += n9;
                    continue;
                }
                Object object3 = CrusstyChunkGenerator.hGet(mhBulkStatesGet, bulkFieldStates, object2);
                boolean bl = false;
                long l3 = System.nanoTime();
                int n14 = n5;
                try {
                    if (n5 == 3) {
                        Object obj = ctorSimpleBit.newInstance(packScratch.globalBits, 4096, Arrays.copyOfRange(packScratch.words, n6, n6 + n9));
                        Object obj2 = ctorData.newInstance(cfgGlobal, obj, globalPaletteObj);
                        CrusstyChunkGenerator.hSet(mhPalDataSet, fPalData, object3, obj2);
                        bl = true;
                    } else if (n5 == 2) {
                        Object object4;
                        Object[] objectArray2 = new Object[n4 + 1];
                        objectArray2[0] = airState;
                        boolean bl2 = airState == null;
                        for (n8 = 0; n8 < n4; ++n8) {
                            int n15 = packScratch.palIds[i * 16 + n8];
                            objectArray2[n8 + 1] = object4 = n15 >= 0 && n15 < sectionStatesById.length ? sectionStatesById[n15] : null;
                            if (object4 != null) continue;
                            bl2 = true;
                        }
                        if (!bl2) {
                            Object object5 = mPalCreate263 ? mPalCreate.invoke(factoryLinear, linearBits, Arrays.asList(objectArray2)) : mPalCreate.invoke(factoryLinear, linearBits, bulkRegistryObj, object3, Arrays.asList(objectArray2));
                            Object obj = ctorSimpleBit.newInstance(4, 4096, Arrays.copyOfRange(packScratch.words, n6, n6 + n9));
                            object4 = ctorData.newInstance(cfgLinear, obj, object5);
                            CrusstyChunkGenerator.hSet(mhPalDataSet, fPalData, object3, object4);
                            bl = true;
                        }
                    }
                }
                catch (Throwable throwable) {
                    bl = false;
                }
                n6 += n9;
                if (!bl) {
                    n14 = 4;
                    n10 = 0;
                    n11 = 0;
                    n12 = 0;
                    n13 = 0;
                    int n16 = i * 4096;
                    for (int j = 0; j < 4096; ++j) {
                        Object object6;
                        n8 = sArray[n16 + j];
                        if (n8 == 0) continue;
                        Object object7 = object6 = n8 < sectionStatesById.length ? sectionStatesById[n8] : null;
                        if (object6 == null) continue;
                        mGetAndSetUnch.invoke(object3, j & 0xF, j >> 8, j >> 4 & 0xF, object6);
                        ++n10;
                        if (n8 < matTicking.length && matTicking[n8]) {
                            ++n11;
                        }
                        if (n8 < matFluidTicking.length && matFluidTicking[n8]) {
                            ++n12;
                        }
                        if (n8 >= matSpecial.length || !matSpecial[n8]) continue;
                        ++n13;
                    }
                }
                CrusstyChunkGenerator.hSetShort(mhNonEmptySet, fNonEmpty, object2, (short)n10);
                CrusstyChunkGenerator.hSetShort(mhTickingBlockSet, fTickingBlock, object2, (short)n11);
                CrusstyChunkGenerator.hSetShort(mhTickingFluidSet, fTickingFluid, object2, (short)n12);
                CrusstyChunkGenerator.hSetShort(mhSpecialSet, fSpecial, object2, (short)n13);
                if (n11 > 0) {
                    Object object8 = CrusstyChunkGenerator.hGet(mhTickingListGet, fTickingList, object2);
                    int n17 = packScratch.tickOff[i];
                    for (n8 = 0; n8 < n3; ++n8) {
                        mTickingAdd.invoke(object8, packScratch.tickPos[n17 + n8]);
                    }
                }
                if (n14 == 1) {
                    GenStats.BULK_FILLED.incrementAndGet();
                } else if (n14 == 4) {
                    if (CrusstyChunkGenerator.uniform2(sArray, i * 4096)) {
                        GenStats.BULK_FILLED.incrementAndGet();
                    } else {
                        GenStats.BULK_MIXED.incrementAndGet();
                    }
                } else {
                    GenStats.BULK_MIXED.incrementAndGet();
                }
                GenStats.LAY_PATH_NS[n14].addAndGet(System.nanoTime() - l3);
                GenStats.LAY_PATH_COUNT[n14].incrementAndGet();
            }
            GenStats.LAY_SEC_TOTAL.addAndGet(System.nanoTime() - l2);
            long l4 = System.nanoTime();
            n5 = CrusstyChunkGenerator.shouldSelfVerify();
            if (packScratch.nHmap > 0 && PACK_HMAP) {
                for (n4 = 0; n4 < packScratch.nHmap; ++n4) {
                    mSetRawData.invoke(packScratch.hmapHms[n4], object, packScratch.hmapTypes[n4], Arrays.copyOfRange(packScratch.hmapWords, n4 * 36, (n4 + 1) * 36));
                }
            }
            GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - l4);
            if (n5 != 0 && packScratch.nHmap > 0) {
                long l5 = System.nanoTime();
                CrusstyChunkGenerator.rebuildHeightmaps(object, sArray, n);
                GenStats.LAY_HMAP_TOTAL.addAndGet(System.nanoTime() - l5);
                for (n3 = 0; n3 < packScratch.nHmap; ++n3) {
                    long[] lArray = Arrays.copyOfRange(packScratch.hmapWords, n3 * 36, (n3 + 1) * 36);
                    long[] lArray2 = (long[])mGetRawData.invoke(packScratch.hmapHms[n3], new Object[0]);
                    if (lArray2 == null || Arrays.equals(lArray, lArray2)) continue;
                    HMAP_MISMATCH.incrementAndGet();
                    if (HMAP_MISMATCH.get() > 3L) continue;
                    LOG.warning("HMAP-MISMATCH n=" + HMAP_MISMATCH.get() + " type=" + String.valueOf(packScratch.hmapTypes[n3]));
                }
            }
            String string = null;
            if (CrusstyChunkGenerator.shouldSelfVerify()) {
                long l6 = System.nanoTime();
                string = CrusstyChunkGenerator.verifyChunk(chunkData, n, n2, sArray);
                GenStats.LAY_VER_TOTAL.addAndGet(System.nanoTime() - l6);
            }
            if (string != null) {
                bulkBroken = true;
                bulkFailReason = "verify " + string;
                LOG.warning("bulk layout self-check failed, repairing chunk via v1: " + string);
                CrusstyChunkGenerator.layoutFull(chunkData, n, n2, sArray, GenStats.MATERIALS);
                return;
            }
        }
        catch (Throwable throwable) {
            bulkBroken = true;
            bulkFailReason = "runtime " + throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
            LOG.warning("pack layout failed once, disabling: " + String.valueOf(throwable));
            CrusstyChunkGenerator.layoutV1(chunkData, n, n2, sArray, GenStats.MATERIALS);
        }
    }

    private static void layoutFull(ChunkGenerator.ChunkData chunkData, int n, int n2, short[] sArray, Material[] materialArray) {
        int n3 = 0;
        for (int i = 0; i < n2; ++i) {
            for (int j = 0; j < 16; ++j) {
                for (int k = 0; k < 16; ++k) {
                    Material material;
                    short s;
                    if ((s = sArray[n3++]) < materialArray.length) {
                        Material material2 = material = s == 0 ? Material.AIR : materialArray[s];
                        if (material == null) continue;
                        chunkData.setBlock(k, i + n, j, material);
                        continue;
                    }
                    Object object = material = bdataById != null && s < bdataById.length ? bdataById[s] : null;
                    if (material == null) continue;
                    chunkData.setRegion(k, i + n, j, k, i + n, j, (BlockData)material);
                }
            }
        }
    }

    static void freeAll() {
        for (CtxPool ctxPool : POOLS.values()) {
            ctxPool.freeAll();
        }
        POOLS.clear();
        CTX.clear();
        LOCKS.clear();
        SEA_CACHE.clear();
        DECO_POOL = null;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static boolean initBeard() {
        Object object = BEARD_LOCK;
        synchronized (object) {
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
                    ctorChunkPos = cChunkPos.getConstructor(Integer.TYPE, Integer.TYPE);
                    mWorldHandle = Class.forName("org.bukkit.craftbukkit.CraftWorld").getMethod("getHandle", new Class[0]);
                    Class<?> clazz = Class.forName("net.minecraft.server.level.ServerLevel");
                    mWorldChunkSource = clazz.getMethod("getChunkSource", new Class[0]);
                    Class<?> clazz2 = Class.forName("net.minecraft.server.level.ServerChunkCache");
                    mGetChunkAtIfLoaded = clazz2.getMethod("getChunkAtIfLoadedImmediately", Integer.TYPE, Integer.TYPE);
                    Class<?> clazz3 = Class.forName("net.minecraft.world.level.chunk.ChunkAccess");
                    mGetAllRefs = clazz3.getMethod("getAllReferences", new Class[0]);
                    mGetStartForStructure = clazz3.getMethod("getStartForStructure", cStructure);
                    mGetChunkFull = clazz2.getMethod("getChunk", Integer.TYPE, Integer.TYPE, cChunkStatus, Boolean.TYPE);
                    mTerrainAdapt = cStructure.getMethod("terrainAdaptation", new Class[0]);
                    mStartGetPieces = cStructureStart.getMethod("getPieces", new Class[0]);
                    mStartIsValid = cStructureStart.getMethod("isValid", new Class[0]);
                    mPieceGetBox = cStructurePiece.getMethod("getBoundingBox", new Class[0]);
                    mPieceIsClose = cStructurePiece.getMethod("isCloseToChunk", cChunkPos, Integer.TYPE);
                    mPoolGetElement = cPoolPiece.getMethod("getElement", new Class[0]);
                    mElementProjection = mPoolGetElement.getReturnType().getMethod("getProjection", new Class[0]);
                    mPoolGetDelta = cPoolPiece.getMethod("getGroundLevelDelta", new Class[0]);
                    mBoxMinX = cBoundingBox.getMethod("minX", new Class[0]);
                    mBoxMinY = cBoundingBox.getMethod("minY", new Class[0]);
                    mBoxMinZ = cBoundingBox.getMethod("minZ", new Class[0]);
                    mBoxMaxX = cBoundingBox.getMethod("maxX", new Class[0]);
                    mBoxMaxY = cBoundingBox.getMethod("maxY", new Class[0]);
                    mBoxMaxZ = cBoundingBox.getMethod("maxZ", new Class[0]);
                    mJGetSX = cJunction.getMethod("getSourceX", new Class[0]);
                    mJGetGY = cJunction.getMethod("getSourceGroundY", new Class[0]);
                    mJGetSZ = cJunction.getMethod("getSourceZ", new Class[0]);
                    mGetJunctions = cPoolPiece.getMethod("getJunctions", new Class[0]);
                    beardReady = true;
                    LOG.info("beardifier bridge ready (vanilla structure terrain adaptation)");
                }
                catch (Throwable throwable) {
                    beardBroken = true;
                    LOG.warning("beardifier bridge unavailable (structure terrain adaptation off): " + String.valueOf(throwable));
                }
                return beardReady;
            }
            return beardReady;
        }
    }

    private static int[] collectBeard(WorldInfo worldInfo, int n, int n2, ChunkGenerator.ChunkData chunkData) {
        if (beardBroken) {
            return EMPTY_BEARD;
        }
        if (!beardReady && !CrusstyChunkGenerator.initBeard()) {
            return EMPTY_BEARD;
        }
        try {
            World world = Bukkit.getWorld((String)worldInfo.getName());
            if (world == null) {
                return EMPTY_BEARD;
            }
            Object object = mWorldHandle.invoke((Object)world, new Object[0]);
            Object object2 = mWorldChunkSource.invoke(object, new Object[0]);
            Object object3 = weakChunkField.get(chunkData);
            if (object3 instanceof WeakReference) {
                Map map;
                WeakReference weakReference = (WeakReference)object3;
                if ((object3 = weakReference.get()) == null) {
                    return EMPTY_BEARD;
                }
                Object object4 = mGetAllRefs.invoke(object3, new Object[0]);
                if (object4 instanceof Map && !(map = (Map)object4).isEmpty()) {
                    object4 = map;
                    Object obj = ctorChunkPos.newInstance(n, n2);
                    Object object5 = cChunkStatus.getField("STRUCTURE_STARTS").get(null);
                    int[] nArray = BEARD_BUF.get();
                    int n3 = 2;
                    int n4 = 0;
                    int n5 = 0;
                    for (Map.Entry entry : object4.entrySet()) {
                        Object v;
                        Object k = entry.getKey();
                        Object object6 = mTerrainAdapt.invoke(k, new Object[0]);
                        if (object6 == null || object6.toString().equals("NONE") || !((v = entry.getValue()) instanceof Iterable)) continue;
                        for (Object t : (Iterable)v) {
                            Object object7;
                            Object object8;
                            long l = (Long)t;
                            int n6 = (int)(l & 0xFFFFFFFFL);
                            int n7 = (int)(l >> 32);
                            Object object9 = BEARD_BLOCK ? mGetChunkFull.invoke(object2, n6, n7, cChunkStatus.getField("STRUCTURE_STARTS").get(null), Boolean.TRUE) : mGetChunkAtIfLoaded.invoke(object2, n6, n7);
                            if (object9 == null || (object8 = mGetStartForStructure.invoke(object9, k)) == null || !((Boolean)mStartIsValid.invoke(object8, new Object[0])).booleanValue() || !((object7 = mStartGetPieces.invoke(object8, new Object[0])) instanceof List)) continue;
                            for (Object e : (List)object7) {
                                Object object10;
                                if (!((Boolean)mPieceIsClose.invoke(e, obj, 12)).booleanValue()) continue;
                                Object object11 = mPieceGetBox.invoke(e, new Object[0]);
                                int n8 = 0;
                                Object object12 = null;
                                if (cPoolPiece.isInstance(e)) {
                                    object10 = mPoolGetElement.invoke(e, new Object[0]);
                                    Object object13 = mElementProjection.invoke(object10, new Object[0]);
                                    if (object13 != null && object13.toString().equals("RIGID")) {
                                        n8 = (Integer)mPoolGetDelta.invoke(e, new Object[0]);
                                    } else {
                                        object12 = mGetJunctions.invoke(e, new Object[0]);
                                    }
                                }
                                if (object12 == null && cPoolPiece.isInstance(e)) {
                                    object12 = mGetJunctions.invoke(e, new Object[0]);
                                }
                                if (n3 + 8 > nArray.length) {
                                    nArray = Arrays.copyOf(nArray, nArray.length * 2);
                                    BEARD_BUF.set(nArray);
                                }
                                nArray[n3++] = (Integer)mBoxMinX.invoke(object11, new Object[0]);
                                nArray[n3++] = (Integer)mBoxMinY.invoke(object11, new Object[0]);
                                nArray[n3++] = (Integer)mBoxMinZ.invoke(object11, new Object[0]);
                                nArray[n3++] = (Integer)mBoxMaxX.invoke(object11, new Object[0]);
                                nArray[n3++] = (Integer)mBoxMaxY.invoke(object11, new Object[0]);
                                nArray[n3++] = (Integer)mBoxMaxZ.invoke(object11, new Object[0]);
                                nArray[n3++] = CrusstyChunkGenerator.adjOrdinal(object6);
                                nArray[n3++] = n8;
                                ++n4;
                                if (!(object12 instanceof List)) continue;
                                object10 = (List)object12;
                                int n9 = n * 16;
                                int n10 = n2 * 16;
                                Iterator iterator = object10.iterator();
                                while (iterator.hasNext()) {
                                    Object e2 = iterator.next();
                                    int n11 = (Integer)mJGetSX.invoke(e2, new Object[0]);
                                    int n12 = (Integer)mJGetSZ.invoke(e2, new Object[0]);
                                    if (n11 <= n9 - 12 || n12 <= n10 - 12 || n11 >= n9 + 15 + 12 || n12 >= n10 + 15 + 12) continue;
                                    if (n3 + 3 > nArray.length) {
                                        nArray = Arrays.copyOf(nArray, nArray.length * 2);
                                        BEARD_BUF.set(nArray);
                                    }
                                    nArray[n3++] = n11;
                                    nArray[n3++] = (Integer)mJGetGY.invoke(e2, new Object[0]);
                                    nArray[n3++] = n12;
                                    ++n5;
                                }
                            }
                        }
                    }
                    if (n4 == 0 && n5 == 0) {
                        return EMPTY_BEARD;
                    }
                    Object object14 = new int[n3];
                    object14[0] = n4;
                    object14[1] = n5;
                    System.arraycopy(nArray, 2, object14, 2, n3 - 2);
                    GenStats.BEARD_PIECES.addAndGet(n4);
                    GenStats.BEARD_CHUNKS.incrementAndGet();
                    return object14;
                }
                return EMPTY_BEARD;
            }
            return EMPTY_BEARD;
        }
        catch (Throwable throwable) {
            int n13 = BEARD_FAILURES.incrementAndGet();
            if (n13 >= 8) {
                beardBroken = true;
            }
            StackTraceElement[] stackTraceElementArray = throwable.getStackTrace();
            StringBuilder stringBuilder = new StringBuilder();
            for (int i = 0; i < 3 && i < stackTraceElementArray.length; ++i) {
                stringBuilder.append(" | at ").append(stackTraceElementArray[i]);
            }
            LOG.warning("beard collection failed " + n13 + "/8" + (beardBroken ? ", disabling" : ", tolerated") + ": " + String.valueOf(throwable) + String.valueOf(stringBuilder));
            return EMPTY_BEARD;
        }
    }

    private static int adjOrdinal(Object object) {
        int n;
        if (object instanceof Enum) {
            Enum enum_ = (Enum)object;
            n = enum_.ordinal();
        } else {
            n = 0;
        }
        return n;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void initBridge(Object object) {
        Object object2 = BRIDGE_LOCK;
        synchronized (object2) {
            if (!bridgeReady && !bridgeBroken) {
                try {
                    weakChunkField = CrusstyChunkGenerator.findField(object.getClass(), "weakChunk");
                    weakChunkField.setAccessible(true);
                    Class<?> clazz = Class.forName("net.minecraft.core.BlockPos");
                    Class<?> clazz2 = Class.forName("net.minecraft.world.level.chunk.ProtoChunk");
                    try {
                        markMethod = clazz2.getMethod("markPosForPostProcessing", clazz);
                    }
                    catch (NoSuchMethodException noSuchMethodException) {
                        markMethod = clazz2.getMethod("markPosForPostprocessing", clazz);
                    }
                    markMethod.setAccessible(true);
                    blockPosCtor = clazz.getConstructor(Integer.TYPE, Integer.TYPE, Integer.TYPE);
                    bridgeReady = true;
                    LOG.info("NMS fluid-update marking bridge ready");
                }
                catch (Throwable throwable) {
                    bridgeBroken = true;
                    LOG.warning("NMS marking bridge unavailable (no fluid postprocessing): " + String.valueOf(throwable));
                }
            }
        }
    }

    private static Field findField(Class<?> clazz, String string) throws NoSuchFieldException {
        for (Class<?> clazz2 = clazz; clazz2 != null; clazz2 = clazz2.getSuperclass()) {
            try {
                return clazz2.getDeclaredField(string);
            }
            catch (NoSuchFieldException noSuchFieldException) {
                continue;
            }
        }
        throw new NoSuchFieldException(string);
    }

    private static void markFluidUpdates(ChunkGenerator.ChunkData chunkData, long[] lArray, int n) {
        if (!bridgeBroken && n > 0) {
            if (!bridgeReady) {
                CrusstyChunkGenerator.initBridge(chunkData);
                if (bridgeBroken || !bridgeReady) {
                    return;
                }
            }
            try {
                Object object = weakChunkField.get(chunkData);
                if (!(object instanceof WeakReference)) {
                    GenStats.BRIDGE_NO_CHUNK.incrementAndGet();
                    return;
                }
                WeakReference weakReference = (WeakReference)object;
                object = weakReference.get();
                if (object == null) {
                    GenStats.BRIDGE_NO_CHUNK.incrementAndGet();
                    return;
                }
                GenStats.MARKS_SEEN.addAndGet(n);
                for (int i = 0; i < n; ++i) {
                    long l = lArray[i];
                    int n2 = (int)(l >> 38);
                    int n3 = (int)(l << 26 >> 38);
                    int n4 = (int)(l << 52 >> 52);
                    Object obj = blockPosCtor.newInstance(n2, n4, n3);
                    markMethod.invoke(object, obj);
                }
                GenStats.MARKS_LANDED.addAndGet(n);
            }
            catch (Throwable throwable) {
                GenStats.BRIDGE_ERROR.incrementAndGet();
                bridgeBroken = true;
                LOG.warning("fluid-update marking failed, disabling bridge: " + String.valueOf(throwable));
            }
        }
    }

    private static void setupDeco(CtxPool ctxPool, World world) {
        if ("1".equals(System.getenv("CRUS_NATIVE_DECO"))) {
            try {
                Class<?> clazz;
                Object object;
                Object object2;
                int n;
                Object object3;
                long l = ctxPool.firstCtx();
                String[] stringArray = ChunkGenNative.decoStates(l);
                String[][] stringArray2 = ChunkGenNative.decoPlan(l);
                if (stringArray == null || stringArray2 == null) {
                    Logger.getLogger("CrusstyGen").warning("native deco: ctx has no deco engine (states=" + (stringArray == null ? "null" : "ok") + " plan=" + (stringArray2 == null ? "null" : "ok") + ") \u2014 vanilla decorations stay");
                    return;
                }
                HashMap<String[], Set<String>> hashMap = new HashMap<String[], Set<String>>();
                PackData packData = CrusstyChunkGenerator.packDataFor(world.getName());
                if (packData != null) {
                    for (int i = 0; i < packData.paths().length; ++i) {
                        object3 = packData.paths()[i];
                        n = ((String)object3).indexOf("/worldgen/biome/");
                        if (n < 0 || !((String)object3).endsWith(".json")) continue;
                        object2 = ((String)object3).substring(0, n) + ":" + ((String)object3).substring(n + "/worldgen/biome/".length(), ((String)object3).length() - 5);
                        hashMap.put((String[])object2, CrusstyChunkGenerator.parseBiomeFeatureRefs(packData.blobs()[i]));
                    }
                }
                String[] stringArray3 = new String[hashMap.size()];
                object3 = new String[hashMap.size()];
                n = 0;
                object2 = hashMap.entrySet().iterator();
                while (object2.hasNext()) {
                    object = object2.next();
                    stringArray3[n] = (String)object.getKey();
                    object3[n] = String.join((CharSequence)"\u0001", (Iterable)object.getValue());
                    ++n;
                }
                if (!hashMap.isEmpty()) {
                    ChunkGenNative.decoBiomeFeaturesFull(l, stringArray3, (String[])object3);
                }
                object = (object2 = ChunkGenNative.ctxBiomeNames(l)) == null ? null : new HashSet<String>(Arrays.asList(object2));
                Object object4 = null;
                try {
                    clazz = Class.forName("org.bukkit.craftbukkit.CraftWorld").getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
                    Object object5 = clazz.getClass().getMethod("getChunkSource", new Class[0]).invoke(clazz, new Object[0]);
                    object4 = object5.getClass().getMethod("getGenerator", new Class[0]).invoke(object5, new Object[0]);
                }
                catch (Throwable throwable) {
                    Logger.getLogger("CrusstyGen").warning("native deco: NMS generator unavailable (hybrid delegate off): " + String.valueOf(throwable));
                }
                if (DECO_SHARED_POOL) {
                    Logger.getLogger("CrusstyGen").warning("deco ctx pool: shared fill pool (CRUS_DECO_SHARED_POOL=1, pre-Q5)");
                    DECO_POOL = ctxPool;
                } else {
                    DECO_POOL = CrusstyChunkGenerator.dedicatedDecoPool(ctxPool, stringArray, stringArray2);
                }
                clazz = Class.forName("com.planeta.crussty.DecoDriver");
                clazz.getMethod("setup", World.class, String[].class, String[][].class, Map.class, Set.class, Object.class).invoke(null, new Object[]{world, stringArray, stringArray2, hashMap, object, object4});
                NATIVE_DECO = true;
                Logger.getLogger("CrusstyGen").warning("native deco engine active (" + stringArray2.length + " steps, " + stringArray.length + " states, " + ((HashSet)object).size() + " possible biomes) \u2014 vanilla decorations off");
            }
            catch (ClassNotFoundException classNotFoundException) {
                Logger.getLogger("CrusstyGen").warning("native deco: DecoDriver absent (vanilla decorations stay)");
            }
            catch (Throwable throwable) {
                Throwable throwable2;
                for (throwable2 = throwable; throwable2.getCause() != null && throwable2.getCause() != throwable2; throwable2 = throwable2.getCause()) {
                }
                Logger.getLogger("CrusstyGen").warning("native deco setup failed; vanilla decorations stay: " + String.valueOf(throwable2));
            }
        }
    }

    private static CtxPool dedicatedDecoPool(CtxPool ctxPool, String[] stringArray, String[][] stringArray2) {
        try {
            int n = 2;
            try {
                n = Math.max(2, Math.min(4, Integer.parseInt(System.getenv("CRUS_DECO_LANES").trim())));
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            int n2 = 0;
            try {
                n2 = Integer.parseInt(System.getenv("CRUS_DECO_POOL_EXTRA").trim());
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            if (n2 < 0) {
                n2 = 0;
            }
            CtxPool ctxPool2 = ctxPool.decoPool(n + n2);
            long l = ctxPool2.firstCtx();
            Object[] objectArray = ChunkGenNative.decoStates(l);
            String[][] stringArray3 = ChunkGenNative.decoPlan(l);
            if (objectArray != null && stringArray3 != null && Arrays.deepEquals(objectArray, stringArray) && Arrays.deepEquals((Object[])stringArray3, (Object[])stringArray2)) {
                Logger.getLogger("CrusstyGen").warning("deco ctx pool: dedicated pool active (" + (n + n2) + " ctxs for " + n + " lanes, deco tables verified against the fill pool) \u2014 CRUS_DECO_SHARED_POOL=1 restores the shared pool");
                return ctxPool2;
            }
            Logger.getLogger("CrusstyGen").warning("deco ctx pool: dedicated ctx deco tables diverge from the fill pool \u2014 sharing the fill pool (CRUS_DECO_SHARED_POOL behavior)");
            return ctxPool;
        }
        catch (Throwable throwable) {
            Logger.getLogger("CrusstyGen").warning("deco ctx pool: dedicated pool creation failed (" + String.valueOf(throwable) + ") \u2014 sharing the fill pool");
            return ctxPool;
        }
    }

    private static void setupOre(CtxPool ctxPool, World world) {
        if ("1".equals(System.getenv("CRUS_NATIVE_ORE"))) {
            try {
                long l = ctxPool.firstCtx();
                String[] stringArray = ChunkGenNative.decoStates(l);
                if (stringArray == null) {
                    Logger.getLogger("CrusstyGen").warning("native ore: ctx has no deco registry (states=null) \u2014 vanilla ores stay");
                    return;
                }
                String[][] stringArray2 = ChunkGenNative.decoPlan(l);
                if (DECO_SHARED_POOL) {
                    Logger.getLogger("CrusstyGen").warning("deco ctx pool: shared fill pool (CRUS_DECO_SHARED_POOL=1, pre-Q5)");
                    DECO_POOL = ctxPool;
                } else {
                    DECO_POOL = CrusstyChunkGenerator.dedicatedDecoPool(ctxPool, stringArray, stringArray2);
                }
                Class.forName("com.planeta.crussty.OreHook").getMethod("setup", World.class, String[].class, String[][].class).invoke(null, new Object[]{world, stringArray, stringArray2});
            }
            catch (Throwable throwable) {
                Logger.getLogger("CrusstyGen").warning("native ore setup failed (vanilla ores stay): " + String.valueOf(throwable));
            }
        }
    }

    private static Set<String> parseBiomeFeatureRefs(byte[] byArray) {
        HashSet<String> hashSet = new HashSet<String>();
        if (byArray == null) {
            return hashSet;
        }
        String string = new String(byArray, StandardCharsets.UTF_8);
        int n = string.indexOf("\"features\"");
        if (n < 0) {
            return hashSet;
        }
        int n2 = string.indexOf(91, n);
        if (n2 < 0) {
            return hashSet;
        }
        int n3 = 0;
        for (int i = n2; i < string.length(); ++i) {
            char c = string.charAt(i);
            if (c == '\"') {
                int n4 = string.indexOf(34, i + 1);
                while (n4 > 0 && string.charAt(n4 - 1) == '\\') {
                    n4 = string.indexOf(34, n4 + 1);
                }
                if (n4 < 0) break;
                if (n3 > 0) {
                    hashSet.add(string.substring(i + 1, n4));
                }
                i = n4;
                continue;
            }
            if (c == '[' || c == '{') {
                ++n3;
                continue;
            }
            if ((c == ']' || c == '}') && --n3 <= 0) break;
        }
        return hashSet;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void setupSurface(CtxPool ctxPool, World world) {
        Object object = SURFACE_RETRY_LOCK;
        synchronized (object) {
            if (!NATIVE_SURFACE) {
                if (!ctxPool.hasPacks && !"1".equals(System.getenv("CRUS_FORCE_NATIVE_SURFACE"))) {
                    Logger.getLogger("CrusstyGen").info("native surface: vanilla world \u2014 Java surface stays (measured winner on 26.3; CRUS_FORCE_NATIVE_SURFACE=1 overrides)");
                } else {
                    CrusstyChunkGenerator.applySurfaceHandshake(ctxPool, world);
                }
            }
        }
    }

    private static void applySurfaceHandshake(CtxPool ctxPool, World world) {
        if ("1".equals(System.getenv("CRUS_NO_NATIVE_SURFACE"))) {
            Logger.getLogger("CrusstyGen").info("native surface DISABLED via CRUS_NO_NATIVE_SURFACE");
        } else if (!TAKEOVER_NOISE && !"1".equals(System.getenv("CRUS_FORCE_NATIVE_SURFACE"))) {
            Logger.getLogger("CrusstyGen").info("native surface handshake deferred (takeover off \u2014 vanilla noise+surface parity state)");
        } else {
            try {
                long l = ctxPool.firstCtx();
                String[] stringArray = ChunkGenNative.surfaceStates(l);
                if (stringArray == null || stringArray.length == 0) {
                    return;
                }
                if (!bulkReady && !bulkBroken) {
                    CrusstyChunkGenerator.initBulk();
                }
                LOG.info("surface handshake: bulkReady=" + bulkReady + " bulkBroken=" + bulkBroken + " reason=" + bulkFailReason);
                Class<?> clazz = Class.forName("com.planeta.crussty.SurfaceSetup");
                clazz.getMethod("apply", long[].class, World.class, String[].class, String.class).invoke(null, ctxPool.all(), world, stringArray, world.getName());
                NATIVE_SURFACE = true;
                Logger.getLogger("CrusstyGen").info("native surface engine active (" + stringArray.length + " states)");
            }
            catch (ClassNotFoundException classNotFoundException) {
                Logger.getLogger("CrusstyGen").info("native surface: mojmap companion absent (vanilla surface stays)");
            }
            catch (Throwable throwable) {
                Throwable throwable2;
                for (throwable2 = throwable; throwable2.getCause() != null && throwable2.getCause() != throwable2; throwable2 = throwable2.getCause()) {
                }
                Logger.getLogger("CrusstyGen").warning("native surface setup failed; vanilla surface stays: " + String.valueOf(throwable2));
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void retrySurface(CtxPool ctxPool, WorldInfo worldInfo) {
        if (!NATIVE_SURFACE) {
            Object object = SURFACE_RETRY_LOCK;
            synchronized (object) {
                for (int i = 0; i < 3 && !NATIVE_SURFACE && !CrusstyChunkGenerator.surfaceRetriedRetryDone(); ++i) {
                    if (i > 0) {
                        try {
                            Thread.sleep(1000L);
                        }
                        catch (InterruptedException interruptedException) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                    try {
                        if (!bulkReady && !bulkBroken) {
                            CrusstyChunkGenerator.initBulk();
                        }
                        if (!bulkReady) {
                            Logger.getLogger("CrusstyGen").warning("surface retry skipped: bulk init unavailable (reason=" + bulkFailReason + ")");
                            return;
                        }
                        World world = Bukkit.getWorld((String)worldInfo.getName());
                        if (world == null) {
                            return;
                        }
                        CrusstyChunkGenerator.applySurfaceHandshake(ctxPool, world);
                        Logger.getLogger("CrusstyGen").info("surface handshake retry[" + i + "] -> NATIVE_SURFACE=" + NATIVE_SURFACE);
                        continue;
                    }
                    catch (Throwable throwable) {
                        Logger.getLogger("CrusstyGen").warning("surface retry failed (vanilla surface stays): " + String.valueOf(throwable));
                    }
                }
                surfaceRetried = true;
            }
        }
    }

    private static boolean surfaceRetriedRetryDone() {
        return surfaceRetried;
    }

    static synchronized short[] extendPalette(String[] stringArray, Function<String, Object> function) {
        if (sectionStatesById == null && !CrusstyChunkGenerator.initBulk()) {
            Logger.getLogger("CrusstyGen").warning("native surface: bulk init failed: " + bulkFailReason);
            return null;
        }
        Object[] objectArray = sectionStatesById;
        if (objectArray != null && matAir != null && globalIdById != null && palIdxScratch != null) {
            Object object;
            int n;
            int n2;
            int n3 = objectArray.length - stringArray.length;
            if (n3 > 0) {
                n2 = 1;
                try {
                    for (n = 0; n < stringArray.length && n2 != 0; ++n) {
                        if (objectArray[n3 + n] == function.apply(stringArray[n])) continue;
                        n2 = 0;
                    }
                }
                catch (Throwable throwable) {
                    n2 = 0;
                }
                if (n2 != 0) {
                    short[] sArray = new short[stringArray.length];
                    for (int i = 0; i < stringArray.length; ++i) {
                        sArray[i] = (short)(n3 + i);
                    }
                    Logger.getLogger("CrusstyGen").info("extendPalette: surface states already present (ids " + n3 + ".." + (n3 + stringArray.length - 1) + ")");
                    return sArray;
                }
            }
            n2 = objectArray.length;
            n = n2 + stringArray.length;
            Object[] objectArray2 = Arrays.copyOf(objectArray, n);
            BlockData[] blockDataArray = bdataById == null ? new BlockData[n] : Arrays.copyOf(bdataById, n);
            boolean[] blArray = Arrays.copyOf(matAir, n);
            boolean[] blArray2 = Arrays.copyOf(matTicking, n);
            boolean[] blArray3 = Arrays.copyOf(matFluidTicking, n);
            boolean[] blArray4 = Arrays.copyOf(matSpecial, n);
            int[] nArray = Arrays.copyOf(globalIdById, n);
            int[] nArray2 = Arrays.copyOf(palIdxScratch, n);
            try {
                Method method;
                Class<?> clazz;
                object = Class.forName("net.minecraft.world.level.block.state.BlockState");
                Method method2 = ((Class)object).getMethod("isAir", new Class[0]);
                Method method3 = ((Class)object).getMethod("isRandomlyTicking", new Class[0]);
                Method method4 = ((Class)object).getMethod("getFluidState", new Class[0]);
                try {
                    clazz = Class.forName("org.bukkit.craftbukkit.block.data.CraftBlockData");
                }
                catch (ClassNotFoundException classNotFoundException) {
                    clazz = Class.forName("org.bukkit.craftbukkit.block.CraftBlockData");
                }
                try {
                    method = clazz.getMethod("fromData", new Class[]{object});
                }
                catch (NoSuchMethodException noSuchMethodException) {
                    method = clazz.getMethod("createData", new Class[]{object});
                }
                Class<?> clazz2 = Class.forName("net.minecraft.world.level.material.FluidState");
                Method method5 = clazz2.getMethod("isRandomlyTicking", new Class[0]);
                Method method6 = clazz2.getMethod("isEmpty", new Class[0]);
                Object object2 = Class.forName("net.minecraft.world.level.block.Block").getField("BLOCK_STATE_REGISTRY").get(null);
                Method method7 = object2.getClass().getMethod("getId", Object.class);
                for (int i = 0; i < stringArray.length; ++i) {
                    Object object3 = function.apply(stringArray[i]);
                    int n4 = n2 + i;
                    objectArray2[n4] = object3;
                    blockDataArray[n4] = (BlockData)method.invoke(null, object3);
                    blArray[n4] = (Boolean)method2.invoke(object3, new Object[0]);
                    blArray2[n4] = (Boolean)method3.invoke(object3, new Object[0]);
                    Object object4 = method4.invoke(object3, new Object[0]);
                    blArray3[n4] = (Boolean)method5.invoke(object4, new Object[0]) != false && (Boolean)method6.invoke(object4, new Object[0]) == false;
                    blArray4[n4] = (Boolean)mSpecialPred.invoke(null, object3);
                    nArray[n4] = (Integer)method7.invoke(object2, object3);
                }
            }
            catch (Throwable throwable) {
                Logger.getLogger("CrusstyGen").warning("native surface: state resolve failed: " + String.valueOf(throwable));
                return null;
            }
            sectionStatesById = objectArray2;
            bdataById = blockDataArray;
            matAir = blArray;
            matTicking = blArray2;
            matFluidTicking = blArray3;
            matSpecial = blArray4;
            globalIdById = nArray;
            opaqueCache.clear();
            palIdxScratch = nArray2;
            object = new short[stringArray.length];
            for (int i = 0; i < stringArray.length; ++i) {
                object[i] = (short)(n2 + i);
            }
            return object;
        }
        LOG.warning("extendPalette: palette globals null (states=" + (objectArray != null) + " matAir=" + (matAir != null) + " gid=" + (globalIdById != null) + " pis=" + (palIdxScratch != null) + " bulkReady=" + bulkReady + " bulkBroken=" + bulkBroken + " reason=" + bulkFailReason + ")");
        return null;
    }

    private static /* synthetic */ void lambda$extractPackData$3(Path path, String string, TreeMap treeMap, Path path2) {
        String string2 = path.relativize(path2).toString().replace('\\', '/');
        String string3 = string + "/" + string2;
        String string4 = CrusstyChunkGenerator.packRel(string3);
        if (string4 != null) {
            try {
                treeMap.put(string4, Files.readAllBytes(path2));
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
    }

    private static /* synthetic */ void lambda$extractPackData$1(Path path, TreeMap treeMap, Path path2) {
        String string = path.relativize(path2).toString().replace('\\', '/');
        String string2 = CrusstyChunkGenerator.packRel(string);
        if (string2 != null) {
            try {
                treeMap.put(string2, Files.readAllBytes(path2));
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
    }

    static {
        TAKEOVER_NOISE = "1".equals(System.getenv("CRUS_NOISE_TAKEOVER"));
        BEARD_BLOCK = TAKEOVER_NOISE || "1".equals(System.getenv("CRUS_BEARD_BLOCK"));
        PACK_ON = "1".equals(System.getenv("CRUS_PACK"));
        PACK_HMAP = !"0".equals(System.getenv("CRUS_PACK_HMAP"));
        PACK_SCRATCH = ThreadLocal.withInitial(PackScratch::new);
        HMAP_MISMATCH = new AtomicLong();
        PACK_BIOME_TEMPS = new ConcurrentHashMap<String, Map<String, float[]>>();
        boolean bl = false;
        try {
            bl = "1".equals(System.getenv("CRUS_NATIVE_CARVERS"));
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        NATIVE_CARVERS = bl;
        bl = false;
        try {
            bl = "1".equals(System.getenv("CRUS_CARVE_IN_FILL"));
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        CARVE_IN_FILL = bl;
        NATIVE_DECO = false;
        int n = 121;
        try {
            String string = System.getenv("CRUS_PACK_FORMAT");
            if (string != null) {
                n = Integer.parseInt(string.trim());
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        PACK_FORMAT = n;
        FILL_MARGIN_LIGHT = CrusstyChunkGenerator.fillMarginLight();
        DIRECT_BATCH = CrusstyChunkGenerator.directEnv("CRUS_DIRECT_BATCH", 6);
        BULK_LOCK = new Object();
        HGET_REPAIR = new ConcurrentHashMap();
        HGET_REPAIR_FAILED = Collections.newSetFromMap(new ConcurrentHashMap());
        UNSAFE = CrusstyChunkGenerator.locateUnsafe();
        TEST_BREAK_UNREFLECT = "1".equals(System.getenv("CRUS_TEST_BREAK_UNREFLECT"));
        opaqueCache = new ConcurrentHashMap<Object, boolean[]>();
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
        PREBUILT_VERIFY = "1".equals(System.getenv("CRUS_PREBUILT_VERIFY"));
        PREBUILT_ON = !"0".equals(System.getenv("CRUS_PREBUILT"));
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
        private final PackData packs;
        private CtxPool decoPool;
        final long heightsCtx;
        final ReentrantLock heightsLock = new ReentrantLock();

        long[] all() {
            return (long[])this.ctxs.clone();
        }

        CtxPool(int n, long l, int n2, int n3, int n4, PackData packData) {
            this(n, l, n2, n3, n4, packData, true);
        }

        /*
         * WARNING - Removed try catching itself - possible behaviour change.
         */
        CtxPool(int n, long l, int n2, int n3, int n4, PackData packData, boolean bl) {
            this.seed = l;
            this.minY = n2;
            this.height = n3;
            this.sea = n4;
            this.packs = packData;
            this.hasPacks = packData != null;
            this.ctxs = new long[n];
            this.locks = new ReentrantLock[n];
            for (int i = 0; i < n; ++i) {
                long l2;
                if (packData != null) {
                    l2 = ChunkGenNative.newCtxAssets(l, n4, packData.paths(), packData.blobs());
                    if (l2 == 0L) {
                        Logger.getLogger("CrusstyGen").warning("native datapack worldgen failed to parse; using embedded vanilla (CHIMERA MODE - terrain will NOT match the packs)");
                    }
                } else {
                    l2 = 0L;
                }
                if (l2 == 0L) {
                    l2 = ChunkGenNative.newCtx(l, n2, n3, n4);
                }
                if (l2 == 0L) {
                    for (int j = 0; j < i; ++j) {
                        ChunkGenNative.freeCtx(this.ctxs[j]);
                    }
                    throw new IllegalStateException("crussty_chunkgen ctx_new failed for seed " + l + " sea " + n4);
                }
                this.ctxs[i] = l2;
                this.locks[i] = new ReentrantLock();
                Set<Long> set = CTX;
                synchronized (set) {
                    CTX.add(l2);
                    continue;
                }
            }
            if (bl) {
                long l3 = packData != null ? ChunkGenNative.newCtxAssets(l, n4, packData.paths(), packData.blobs()) : 0L;
                if (l3 == 0L) {
                    l3 = ChunkGenNative.newCtx(l, n2, n3, n4);
                }
                if (l3 == 0L) {
                    for (int i = 0; i < n; ++i) {
                        ChunkGenNative.freeCtx(this.ctxs[i]);
                    }
                    throw new IllegalStateException("crussty_chunkgen heights ctx_new failed for seed " + l);
                }
                this.heightsCtx = l3;
                Set<Long> set = CTX;
                synchronized (set) {
                    CTX.add(l3);
                }
            } else {
                this.heightsCtx = 0L;
            }
        }

        synchronized CtxPool decoPool(int n) {
            if (this.decoPool == null) {
                this.decoPool = new CtxPool(n, this.seed, this.minY, this.height, this.sea, this.packs, false);
            }
            return this.decoPool;
        }

        long firstCtx() {
            return this.ctxs[0];
        }

        long[] allWithHeights() {
            long[] lArray = new long[this.ctxs.length + 1];
            System.arraycopy(this.ctxs, 0, lArray, 0, this.ctxs.length);
            lArray[this.ctxs.length] = this.heightsCtx;
            return lArray;
        }

        long acquire(ReentrantLock[] reentrantLockArray) {
            int n;
            int n2 = this.ctxs.length;
            int n3 = Math.floorMod(this.rr.getAndIncrement(), n2);
            for (n = 0; n < n2; ++n) {
                int n4 = (n3 + n) % n2;
                if (!this.locks[n4].tryLock()) continue;
                reentrantLockArray[0] = this.locks[n4];
                return this.ctxs[n4];
            }
            n = n3 % n2;
            this.locks[n].lock();
            reentrantLockArray[0] = this.locks[n];
            return this.ctxs[n];
        }

        void freeAll() {
            for (long l : this.ctxs) {
                ChunkGenNative.freeCtx(l);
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

    private record PackData(String[] paths, byte[][] blobs, int hash) {
    }

    private record WorldKey(long seed, int seaLevel, int packHash) {
    }

    private static final class JsonScanner {
        private final String s;

        JsonScanner(String string) {
            this.s = string;
        }

        int len() {
            return this.s.length();
        }

        char charAt(int n) {
            return this.s.charAt(n);
        }

        String slice(int n, int n2) {
            return this.s.substring(n, Math.min(n2, this.s.length()));
        }

        int indexOfNonWs(int n) {
            int n2;
            for (n2 = Math.max(0, n); n2 < this.s.length() && Character.isWhitespace(this.s.charAt(n2)); ++n2) {
            }
            return n2 < this.s.length() ? n2 : -1;
        }

        int findKey(String string) {
            return this.findKeyFrom(string, 0);
        }

        int findKeyFrom(String string, int n) {
            String string2 = "\"" + string + "\"";
            int n2 = this.s.indexOf(string2, Math.max(0, n));
            while (n2 >= 0) {
                int n3 = this.indexOfNonWs(n2 + string2.length());
                if (n3 >= 0 && this.s.charAt(n3) == ':') {
                    return n2;
                }
                n2 = this.s.indexOf(string2, n2 + 1);
            }
            return -1;
        }

        int findStringEnd(int n) {
            for (int i = n + 1; i < this.s.length(); ++i) {
                char c = this.s.charAt(i);
                if (c == '\\') {
                    ++i;
                    continue;
                }
                if (c != '\"') continue;
                return i + 1;
            }
            return -1;
        }
    }

    static interface CrusstyFiller {
        public int fill(long var1, int var3, int var4, int[] var5);
    }

    private static final class CachedFill {
        final short[] out;
        final long[] marks;
        final int nMarks;
        volatile Prebuilt pb;

        CachedFill(short[] sArray, long[] lArray, int n) {
            this.out = sArray;
            this.marks = lArray;
            this.nMarks = n;
        }
    }

    private static final class Prebuilt {
        final byte[] mode = new byte[24];
        final Object[] palData = new Object[24];
        final Object[] tickList = new Object[24];
        final short[] nonEmpty = new short[24];
        final short[] tickCnt = new short[24];
        final short[] fluidCnt = new short[24];
        final short[] specCnt = new short[24];
        final long[] hmapWords;
        final Object[] hmapTypes;
        final int nHmap;

        Prebuilt(long[] lArray, Object[] objectArray, int n) {
            this.hmapWords = lArray;
            this.hmapTypes = objectArray;
            this.nHmap = n;
        }
    }

    private static final class PackScratch {
        final int[] secMeta = new int[96];
        final int[] counters = new int[96];
        final int[] palIds = new int[384];
        final int[] tickOff = new int[24];
        long[] words = new long[16392];
        short[] tickPos = new short[8192];
        long[] hmapWords = new long[288];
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

        private PackScratch() {
        }
    }
}

