/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.core.BlockPos
 *  net.minecraft.core.Holder
 *  net.minecraft.core.Holder$Reference
 *  net.minecraft.core.Registry
 *  net.minecraft.core.RegistryAccess
 *  net.minecraft.core.registries.Registries
 *  net.minecraft.resources.Identifier
 *  net.minecraft.resources.ResourceKey
 *  net.minecraft.server.level.ServerLevel
 *  net.minecraft.server.level.WorldGenRegion
 *  net.minecraft.util.Mth
 *  net.minecraft.util.RandomSource
 *  net.minecraft.world.level.ChunkPos
 *  net.minecraft.world.level.WorldGenLevel
 *  net.minecraft.world.level.biome.BiomeManager
 *  net.minecraft.world.level.chunk.ChunkGenerator
 *  net.minecraft.world.level.levelgen.WorldgenRandom
 *  net.minecraft.world.level.levelgen.Xoroshiro128PlusPlus
 *  net.minecraft.world.level.levelgen.XoroshiroRandomSource
 *  net.minecraft.world.level.levelgen.feature.AbstractOreFeature
 *  net.minecraft.world.level.levelgen.placement.PlacedFeature
 *  org.bukkit.Bukkit
 *  org.bukkit.World
 */
package com.planeta.crussty;

import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.CrusstyChunkGenerator;
import com.planeta.crussty.CrusstyOreFeature;
import com.planeta.crussty.DecoDriver;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.Xoroshiro128PlusPlus;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.feature.AbstractOreFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.bukkit.Bukkit;
import org.bukkit.World;
import sun.misc.Unsafe;

public final class OreHook {
    private static final Logger LOG = Logger.getLogger("CrusstyGen");
    private static volatile boolean ON = false;
    private static volatile boolean SWAPPED = false;
    private static final Unsafe UNSAFE;
    private static volatile Field F_WGR_SOURCE;
    private static volatile Field F_XORO_ENGINE;
    private static volatile Field F_ENGINE_LO;
    private static volatile Field F_ENGINE_HI;
    private static final ThreadLocal<int[]> OPS;
    private static final ThreadLocal<long[]> LAST_CHUNK;
    private static final LongAdder RUNS;
    private static final LongAdder OPS_APPLIED;
    private static final LongAdder FALLBACKS;
    private static volatile long LAST_LOG_MS;
    private static final AtomicInteger TRACE_LEFT;
    private static final AtomicInteger AUDIT_BUDGET;
    private static final String AUDIT_NAME;

    private OreHook() {
    }

    public static boolean on() {
        return ON;
    }

    public static synchronized void setup(World world, String[] stringArray, String[][] stringArray2) {
        if (!ON && !SWAPPED) {
            try {
                if (UNSAFE == null) {
                    throw new IllegalStateException("sun.misc.Unsafe unavailable");
                }
                if (stringArray2 == null) {
                    throw new IllegalStateException("native plan is null (no deco engine)");
                }
                DecoDriver.setupOreTables(world, stringArray);
                OreHook.initReflection();
                int n = OreHook.swapFeatures(stringArray2);
                SWAPPED = true;
                ON = true;
                LOG.warning("ore hook ACTIVE: " + n + " ore features -> CrusstyOreFeature (native expansion inside vanilla decorate; CRUS_NATIVE_ORE=1)");
            }
            catch (Throwable throwable) {
                LOG.warning("ore hook setup failed (vanilla ores stay): " + String.valueOf(throwable));
            }
        }
    }

    private static void initReflection() throws Exception {
        if (F_WGR_SOURCE == null) {
            Field field = WorldgenRandom.class.getDeclaredField("randomSource");
            field.setAccessible(true);
            Field field2 = XoroshiroRandomSource.class.getDeclaredField("randomNumberGenerator");
            field2.setAccessible(true);
            Field field3 = Xoroshiro128PlusPlus.class.getDeclaredField("seedLo");
            field3.setAccessible(true);
            Field field4 = Xoroshiro128PlusPlus.class.getDeclaredField("seedHi");
            field4.setAccessible(true);
            F_WGR_SOURCE = field;
            F_XORO_ENGINE = field2;
            F_ENGINE_LO = field3;
            F_ENGINE_HI = field4;
        }
    }

    static long[] engineState(RandomSource randomSource) {
        try {
            Object object;
            WorldgenRandom worldgenRandom;
            RandomSource randomSource2 = randomSource;
            if (randomSource instanceof WorldgenRandom) {
                worldgenRandom = (WorldgenRandom)randomSource;
                object = F_WGR_SOURCE.get(worldgenRandom);
                if (!(object instanceof RandomSource)) {
                    return null;
                }
                randomSource2 = (RandomSource)object;
            }
            if (randomSource2 instanceof XoroshiroRandomSource) {
                long[] lArray;
                worldgenRandom = (XoroshiroRandomSource)randomSource2;
                object = F_XORO_ENGINE.get(worldgenRandom);
                if (object == null) {
                    lArray = null;
                } else {
                    long[] lArray2 = new long[2];
                    lArray2[0] = (Long)F_ENGINE_LO.get(object);
                    lArray = lArray2;
                    lArray2[1] = (Long)F_ENGINE_HI.get(object);
                }
                return lArray;
            }
            return null;
        }
        catch (Throwable throwable) {
            return null;
        }
    }

    private static int swapFeatures(String[][] stringArray) throws Exception {
        Field field = Holder.Reference.class.getDeclaredField("value");
        long l = UNSAFE.objectFieldOffset(field);
        Registry registry = OreHook.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE);
        HashSet<Holder.Reference> hashSet = new HashSet<Holder.Reference>();
        int n = 0;
        for (String[] stringArray2 : stringArray) {
            if (stringArray2 == null) continue;
            for (String string : stringArray2) {
                Object object2;
                Holder.Reference reference;
                Holder holder;
                Optional optional;
                if (string == null || string.isEmpty() || (optional = registry.get(Identifier.parse((String)string))).isEmpty()) continue;
                PlacedFeature placedFeature = (PlacedFeature)((Holder.Reference)optional.get()).value();
                try {
                    holder = placedFeature.feature();
                }
                catch (Throwable throwable) {
                    continue;
                }
                if (!(holder instanceof Holder.Reference) || !hashSet.add(reference = (Holder.Reference)holder) || !((object2 = reference.value()) instanceof AbstractOreFeature)) continue;
                AbstractOreFeature abstractOreFeature = (AbstractOreFeature)object2;
                object2 = reference.unwrapKey().map(object -> ((ResourceKey)object).identifier().toString()).orElse(null);
                if (object2 == null) continue;
                UNSAFE.putObject(holder, l, (Object)new CrusstyOreFeature((String)object2, abstractOreFeature));
                ++n;
            }
        }
        return n;
    }

    private static RegistryAccess registryAccess() throws Exception {
        World world = (World)Bukkit.getWorlds().get(0);
        Object object = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
        return ((ServerLevel)object).registryAccess();
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    static Boolean place(String string, int n, float f, String[] stringArray, String[] stringArray2, WorldGenLevel worldGenLevel, ChunkGenerator chunkGenerator, RandomSource randomSource, BlockPos blockPos) {
        DecoDriver decoDriver = DecoDriver.oreBridge();
        if (decoDriver == null || !ON) {
            return null;
        }
        if (worldGenLevel instanceof WorldGenRegion) {
            Boolean bl;
            ReentrantLock[] reentrantLockArray;
            long l;
            ArrayList<String> arrayList;
            WorldGenRegion worldGenRegion = (WorldGenRegion)worldGenLevel;
            long[] lArray = OreHook.engineState(randomSource);
            if (lArray == null) {
                return OreHook.fallback(string, "rng");
            }
            boolean bl2 = (AUDIT_NAME.isEmpty() ? TRACE_LEFT.getAndDecrement() > 0 : string.contains(AUDIT_NAME)) && AUDIT_BUDGET.getAndDecrement() > 0;
            ArrayList<String> arrayList2 = arrayList = bl2 ? new ArrayList<String>() : null;
            if (bl2) {
                decoDriver.hookRegion(worldGenRegion);
                try {
                    OreHook.traceShadow(string, n, f, stringArray, stringArray2, blockPos, lArray, decoDriver, worldGenRegion, arrayList);
                }
                catch (Throwable throwable) {
                    LOG.warning("ore-shadow failed: " + String.valueOf(throwable));
                }
                finally {
                    decoDriver.hookRegion(null);
                }
            }
            if ((l = CrusstyChunkGenerator.decoAcquire(reentrantLockArray = new ReentrantLock[1])) == 0L) {
                return OreHook.fallback(string, "ctx");
            }
            try {
                int n2;
                int[] nArray;
                boolean bl3;
                ChunkPos chunkPos = worldGenRegion.getCenter();
                int n3 = chunkPos.x();
                int n4 = chunkPos.z();
                int n5 = n3 << 4;
                int n6 = n4 << 4;
                long[] lArray2 = LAST_CHUNK.get();
                if (lArray2 == null) {
                    lArray2 = new long[3];
                    LAST_CHUNK.set(lArray2);
                }
                boolean bl4 = bl3 = lArray2[2] == 0L || lArray2[0] != (long)n3 || lArray2[1] != (long)n4;
                if (bl3) {
                    if (AUDIT_BUDGET.get() > 0) {
                        TRACE_LEFT.set(2);
                    }
                    long l2 = 0L;
                    try {
                        l2 = BiomeManager.obfuscateSeed((long)worldGenRegion.getSeed());
                    }
                    catch (Throwable throwable) {
                        // empty catch block
                    }
                    ChunkGenNative.decoChunkBegin(l, n3, n4, worldGenRegion.getMinSectionY(), l2);
                    lArray2[0] = n3;
                    lArray2[1] = n4;
                    lArray2[2] = 1L;
                }
                if ((nArray = OPS.get()) == null) {
                    nArray = new int[393216];
                    OPS.set(nArray);
                }
                decoDriver.hookRegion(worldGenRegion);
                try {
                    n2 = ChunkGenNative.oreRunConfigured(l, lArray[0], lArray[1], n5, worldGenRegion.getMinY(), n6, worldGenRegion.getMaxY(), blockPos.getX(), blockPos.getY(), blockPos.getZ(), string, (Object)decoDriver, nArray);
                }
                finally {
                    decoDriver.hookRegion(null);
                }
                if (n2 >= 0) {
                    if (bl2) {
                        LOG.warning("[audit-ctx] c=" + n3 + "," + n4 + " h=" + l);
                        for (String string2 : arrayList) {
                            LOG.warning("[audit-vanilla] " + string2);
                        }
                        for (int i = 0; i < n2; ++i) {
                            LOG.warning("[audit-native] " + (nArray[i * 6] + n5) + " " + nArray[i * 6 + 1] + " " + (nArray[i * 6 + 2] + n6) + " " + DecoDriver.stateAt(nArray[i * 6 + 3]));
                        }
                        LOG.warning("[audit-end] c=" + n3 + "," + n4 + " h=" + l + " native_ops=" + n2 + " vanilla_cells=" + arrayList.size());
                    }
                    int n7 = 0;
                    for (int i = 0; i < n2; ++i) {
                        if (!DecoDriver.applyOpStatic(worldGenRegion, n5, n6, nArray, i * 6)) continue;
                        ++n7;
                    }
                    RUNS.increment();
                    OPS_APPLIED.add(n7);
                    OreHook.rateLog();
                    Boolean bl5 = Boolean.TRUE;
                    return bl5;
                }
                bl = OreHook.fallback(string, "native" + n2);
            }
            finally {
                CrusstyChunkGenerator.decoRelease(reentrantLockArray);
            }
            return bl;
        }
        return OreHook.fallback(string, "level");
    }

    private static Boolean fallback(String string, String string2) {
        FALLBACKS.increment();
        if (FALLBACKS.sum() <= 8L) {
            LOG.warning("ore hook fallback (" + string2 + ") feature=" + string + " -> vanilla OreFeature (bit-exact)");
        }
        return null;
    }

    private static long draw(long[] lArray) {
        long l = lArray[0];
        long l2 = lArray[1];
        long l3 = Long.rotateLeft(l + l2, 17) + l;
        lArray[0] = Long.rotateLeft(l, 49) ^ (l2 ^= l) ^ l2 << 21;
        lArray[1] = Long.rotateLeft(l2, 28);
        return l3;
    }

    private static int nextBits(long[] lArray, int n) {
        return (int)(OreHook.draw(lArray) >>> 64 - n);
    }

    private static int nextIntB(long[] lArray, int n) {
        int n2;
        int n3;
        if ((n & -n) == n) {
            return (int)((long)n * (long)OreHook.nextBits(lArray, 31) >> 31);
        }
        while ((n3 = OreHook.nextBits(lArray, 31)) - (n2 = n3 % n) + (n - 1) < 0) {
        }
        return n2;
    }

    private static float nextF32(long[] lArray) {
        return (float)OreHook.nextBits(lArray, 24) * 5.9604645E-8f;
    }

    private static double nextF64(long[] lArray) {
        long l = ((long)OreHook.nextBits(lArray, 26) << 27) + (long)OreHook.nextBits(lArray, 27);
        return (float)l * 1.110223E-16f;
    }

    private static void traceShadow(String string, int n, float f, String[] stringArray, String[] stringArray2, BlockPos blockPos, long[] lArray, DecoDriver decoDriver, WorldGenRegion worldGenRegion, ArrayList<String> arrayList) {
        long[] lArray2 = new long[]{lArray[0], lArray[1]};
        float f2 = OreHook.nextF32(lArray2) * (float)Math.PI;
        float f3 = (float)n / 8.0f;
        int n2 = Mth.ceil((float)(((float)n / 16.0f * 2.0f + 1.0f) / 2.0f));
        double d = (double)blockPos.getX() + Math.sin(f2) * (double)f3;
        double d2 = (double)blockPos.getX() - Math.sin(f2) * (double)f3;
        double d3 = (double)blockPos.getZ() + Math.cos(f2) * (double)f3;
        double d4 = (double)blockPos.getZ() - Math.cos(f2) * (double)f3;
        double d5 = blockPos.getY() + OreHook.nextIntB(lArray2, 3) - 2;
        double d6 = blockPos.getY() + OreHook.nextIntB(lArray2, 3) - 2;
        int n3 = blockPos.getX() - Mth.ceil((float)f3) - n2;
        int n4 = blockPos.getY() - 2 - n2;
        int n5 = blockPos.getZ() - Mth.ceil((float)f3) - n2;
        int n6 = 2 * (Mth.ceil((float)f3) + n2);
        int n7 = 2 * (2 + n2);
        arrayList.add("hdr " + string + " o=(" + blockPos.getX() + "," + blockPos.getY() + "," + blockPos.getZ() + ") size=" + n + " disc=" + f + " st=(" + lArray[0] + "," + lArray[1] + ") f=" + f2 + " box=(" + n3 + "," + n4 + "," + n5 + ") w=" + n6 + " h=" + n7);
        boolean bl = false;
        block0: for (int i = n3; i <= n3 + n6; ++i) {
            for (int j = n5; j <= n5 + n6; ++j) {
                if (n4 > decoDriver.height(2, i, j)) continue;
                bl = true;
                break block0;
            }
        }
        if (!bl) {
            arrayList.add("gate=false");
        } else {
            double d7;
            int n8;
            double[] dArray = new double[n];
            double[] dArray2 = new double[n];
            double[] dArray3 = new double[n];
            double[] dArray4 = new double[n];
            for (n8 = 0; n8 < n; ++n8) {
                float f4 = (float)n8 / (float)n;
                dArray[n8] = Mth.lerp((double)f4, (double)d, (double)d2);
                dArray2[n8] = Mth.lerp((double)f4, (double)d5, (double)d6);
                dArray3[n8] = Mth.lerp((double)f4, (double)d3, (double)d4);
                d7 = OreHook.nextF64(lArray2) * (double)n / 16.0;
                float f5 = Mth.sin((double)((float)Math.PI * f4));
                dArray4[n8] = ((double)(f5 + 1.0f) * d7 + 1.0) / 2.0;
            }
            for (n8 = 0; n8 < n - 1; ++n8) {
                if (dArray4[n8] <= 0.0) continue;
                for (int i = n8 + 1; i < n; ++i) {
                    if (dArray4[i] <= 0.0 || !((d7 = dArray4[n8] - dArray4[i]) * d7 > (dArray[n8] - dArray[i]) * (dArray[n8] - dArray[i]) + (dArray2[n8] - dArray2[i]) * (dArray2[n8] - dArray2[i]) + (dArray3[n8] - dArray3[i]) * (dArray3[n8] - dArray3[i]))) continue;
                    if (d7 > 0.0) {
                        dArray4[i] = -1.0;
                        continue;
                    }
                    dArray4[n8] = -1.0;
                }
            }
            HashSet<Long> hashSet = new HashSet<Long>();
            int n9 = worldGenRegion.getCenter().x() << 4;
            int n10 = worldGenRegion.getCenter().z() << 4;
            for (int i = 0; i < n; ++i) {
                double d8 = dArray4[i];
                if (d8 < 0.0) continue;
                int n11 = Math.max((int)Math.floor(dArray[i] - d8), n3);
                int n12 = Math.max((int)Math.floor(dArray2[i] - d8), n4);
                int n13 = Math.max((int)Math.floor(dArray3[i] - d8), n5);
                int n14 = Math.max((int)Math.floor(dArray[i] + d8), n11);
                int n15 = Math.max((int)Math.floor(dArray2[i] + d8), n12);
                int n16 = Math.max((int)Math.floor(dArray3[i] + d8), n13);
                for (int j = n11; j <= n14; ++j) {
                    double d9 = ((double)j + 0.5 - dArray[i]) / d8;
                    if (!(d9 * d9 < 1.0)) continue;
                    for (int k = n12; k <= n15; ++k) {
                        double d10 = ((double)k + 0.5 - dArray2[i]) / d8;
                        if (!(d9 * d9 + d10 * d10 < 1.0)) continue;
                        for (int i2 = n13; i2 <= n16; ++i2) {
                            long l;
                            double d11 = ((double)i2 + 0.5 - dArray3[i]) / d8;
                            if (!(d9 * d9 + d10 * d10 + d11 * d11 < 1.0) || !hashSet.add(l = (long)(j - n3) + (long)(k - n4) * (long)n6 + (long)(i2 - n5) * (long)n6 * (long)n7)) continue;
                            if (j >= n9 - 16 && j <= n9 + 47 && i2 >= n10 - 16 && i2 <= n10 + 47) {
                                if (k >= worldGenRegion.getMinY() && k <= worldGenRegion.getMaxY()) {
                                    boolean bl2 = false;
                                    for (int i3 = 0; i3 < stringArray.length && !bl2; ++i3) {
                                        boolean bl3;
                                        boolean bl4;
                                        String string2 = stringArray[i3];
                                        boolean bl5 = bl4 = string2.startsWith("minecraft:") ? decoDriver.tagIs(j, k, i2, string2) : false;
                                        if (!bl4) {
                                            arrayList.add("vc " + j + " " + k + " " + i2 + " t" + i3 + " tag=false read=" + decoDriver.stateFull(j, k, i2));
                                            continue;
                                        }
                                        if (f <= 0.0f) {
                                            bl3 = true;
                                        } else if (f >= 1.0f) {
                                            bl3 = false;
                                        } else {
                                            boolean bl6 = bl3 = OreHook.nextF32(lArray2) < f;
                                        }
                                        if (bl3) {
                                            bl2 = true;
                                        } else {
                                            boolean bl7 = decoDriver.isAir(j + 1, k, i2) || decoDriver.isAir(j - 1, k, i2) || decoDriver.isAir(j, k + 1, i2) || decoDriver.isAir(j, k - 1, i2) || decoDriver.isAir(j, k, i2 + 1) || decoDriver.isAir(j, k, i2 - 1);
                                            boolean bl8 = bl2 = !bl7;
                                            if (bl7) {
                                                arrayList.add("vc " + j + " " + k + " " + i2 + " t" + i3 + " air=true");
                                            }
                                        }
                                        if (!bl2) continue;
                                        arrayList.add("vw " + j + " " + k + " " + i2 + " t" + i3);
                                    }
                                    continue;
                                }
                                arrayList.add("vw " + j + " " + k + " " + i2 + " outside-height");
                                continue;
                            }
                            arrayList.add("vw " + j + " " + k + " " + i2 + " out-of-region");
                        }
                    }
                }
            }
        }
    }

    private static void rateLog() {
        long l;
        long l2 = RUNS.sum();
        if ((l2 & 0xFFFL) == 0L && (l = System.currentTimeMillis()) - LAST_LOG_MS > 20000L) {
            LAST_LOG_MS = l;
            LOG.warning("ore hook: runs=" + l2 + " ops=" + OPS_APPLIED.sum() + " fallbacks=" + FALLBACKS.sum());
        }
    }

    static {
        Unsafe unsafe = null;
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            unsafe = (Unsafe)field.get(null);
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        UNSAFE = unsafe;
        OPS = new ThreadLocal();
        LAST_CHUNK = new ThreadLocal();
        RUNS = new LongAdder();
        OPS_APPLIED = new LongAdder();
        FALLBACKS = new LongAdder();
        LAST_LOG_MS = 0L;
        TRACE_LEFT = new AtomicInteger(2);
        AUDIT_BUDGET = new AtomicInteger(60);
        AUDIT_NAME = System.getenv().getOrDefault("CRUS_ORE_AUDIT_NAME", "ore_coal");
    }
}

