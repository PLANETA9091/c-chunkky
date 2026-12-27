/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.util.BitStorage
 *  net.minecraft.world.level.block.state.BlockState
 *  net.minecraft.world.level.chunk.ChunkAccess
 *  net.minecraft.world.level.chunk.Palette
 *  net.minecraft.world.level.chunk.PalettedContainer$Data
 *  org.bukkit.World
 */
package com.planeta.crussty;

import com.planeta.crussty.CarverStats;
import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.CrusstyChunkGenerator;
import com.planeta.crussty.GenStats;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.bukkit.World;

public final class CarverDriver {
    private static final Logger LOG = Logger.getLogger("CrusstyGen");
    private static volatile boolean ACTIVE = false;
    private static volatile long SEED;
    private static final boolean CARVER_FUSE;
    private static final ThreadLocal<long[]> TL_OPS;
    private static final ThreadLocal<long[]> TL_MARKS;
    private static volatile Object[] STATES_BY_ID;
    private static volatile Object AIR_STATE;
    private static volatile Object WATER_STATE;
    private static volatile Object LAVA_STATE;
    private static IdentityHashMap<Object, Short> ID_OF;
    private static final Field F_STORAGE;
    private static final Field F_PALETTE;
    private static final Method M_GET_AND_SET;
    private static final Method M_RECOUNT;
    private static final Method M_SEC_SET;
    private static final MethodHandle MH_SEC_SET;
    private static volatile boolean markBroken;
    private static Method markMethod;
    private static Object blockPosCtor;

    static boolean fuseActive() {
        return CARVER_FUSE;
    }

    private CarverDriver() {
    }

    public static void setup(World world, long l) throws Exception {
        Object[] objectArray = CrusstyChunkGenerator.bulkStatesById();
        if (objectArray != null && objectArray.length >= 22) {
            STATES_BY_ID = objectArray;
            AIR_STATE = objectArray[0];
            WATER_STATE = objectArray[3];
            LAVA_STATE = objectArray[17];
            ID_OF = new IdentityHashMap();
            for (short s = 0; s < objectArray.length; s = (short)((short)(s + 1))) {
                if (objectArray[s] == null) continue;
                ID_OF.put(objectArray[s], s);
            }
        } else {
            throw new IllegalStateException("bulk states table unavailable (bulk layout must init first)");
        }
        SEED = l;
        ACTIVE = true;
        LOG.info("native carvers active (CRUS_NATIVE_CARVERS=1, generateCaves hook)");
    }

    public static boolean active() {
        return ACTIVE;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     * Unable to fully structure code
     * Could not resolve type clashes
     */
    public static void carveNative(ChunkAccess var0, int var1_1, int var2_2) {
        block22: {
            block21: {
                block20: {
                    if (!CarverDriver.ACTIVE) break block22;
                    var3_3 = System.nanoTime();
                    var5_4 = System.nanoTime();
                    var7_5 = new ReentrantLock[1];
                    var8_6 = CrusstyChunkGenerator.decoAcquire(var7_5);
                    CarverStats.ACQ.addAndGet(System.nanoTime() - var5_4);
                    if (var8_6 == 0L) break block22;
                    var10_7 = System.nanoTime();
                    var12_8 = var0.getMinSectionY();
                    var13_10 = var0.getSectionsCount();
                    var14_11 = new int[24];
                    var15_12 = new int[24];
                    var16_13 = new int[24];
                    var17_14 = new ArrayList<long[]>();
                    var18_15 = new ArrayList<short[]>();
                    var19_16 = 0;
                    var20_17 = 0;
                    for (var21_18 = 0; var21_18 < 24; ++var21_18) {
                        if (var21_18 >= var13_10) {
                            var14_11[var21_18] = -1;
                            var15_12[var21_18] = var19_16;
                            var16_13[var21_18] = var20_17;
                            continue;
                        }
                        var22_20 = var0.getSection(var21_18);
                        if (var22_20 != null && !var22_20.hasOnlyAir()) {
                            var23_22 = var22_20.getStates();
                            var24_23 /* !! */  = (long[])var23_22.data;
                            var25_24 /* !! */  = (BitStorage)CarverDriver.F_STORAGE.get(var24_23 /* !! */ );
                            var26_26 = (Palette)CarverDriver.F_PALETTE.get(var24_23 /* !! */ );
                            var14_11[var21_18] = var27_27 = var25_24 /* !! */ .getBits();
                            if (var27_27 == 0) {
                                var15_12[var21_18] = var19_16;
                                var16_13[var21_18] = var20_17++;
                                var18_15.add(new short[]{CarverDriver.idOf(var26_26.valueFor(0))});
                                continue;
                            }
                            var28_29 = var25_24 /* !! */ .getRaw();
                            var29_30 = var26_26.getSize();
                            var30_31 = new short[var29_30];
                            for (var31_33 = 0; var31_33 < var29_30; ++var31_33) {
                                var30_31[var31_33] = CarverDriver.idOf(var26_26.valueFor(var31_33));
                            }
                            var15_12[var21_18] = var19_16;
                            var16_13[var21_18] = var20_17;
                            var17_14.add(var28_29);
                            var19_16 += var28_29.length;
                            var18_15.add(var30_31);
                            var20_17 += var29_30;
                            continue;
                        }
                        var14_11[var21_18] = 0;
                        var15_12[var21_18] = var19_16;
                        var16_13[var21_18] = var20_17++;
                        var18_15.add(new short[]{0});
                    }
                    var21_19 = new long[var19_16];
                    var22_21 = 0;
                    for (long[] var24_23 : var17_14) {
                        System.arraycopy(var24_23 /* !! */ , 0, var21_19, var22_21, var24_23 /* !! */ .length);
                        var22_21 += var24_23 /* !! */ .length;
                    }
                    var23_22 = new short[var20_17];
                    var22_21 = 0;
                    var24_23 /* !! */  = (long[])var18_15.iterator();
                    while (var24_23 /* !! */ .hasNext()) {
                        var25_24 /* !! */  = (BitStorage)((short[])var24_23 /* !! */ .next());
                        System.arraycopy(var25_24 /* !! */ , 0, var23_22, var22_21, ((BitStorage)var25_24 /* !! */ ).length);
                        var22_21 += ((BitStorage)var25_24 /* !! */ ).length;
                    }
                    var24_23 /* !! */  = new int[72];
                    System.arraycopy(var14_11, 0, var24_23 /* !! */ , 0, 24);
                    System.arraycopy(var15_12, 0, var24_23 /* !! */ , 24, 24);
                    System.arraycopy(var16_13, 0, var24_23 /* !! */ , 48, 24);
                    CarverStats.PACK.addAndGet(System.nanoTime() - var10_7);
                    CarverStats.N.incrementAndGet();
                    var25_25 = System.nanoTime();
                    if (!CarverDriver.CARVER_FUSE) ** GOTO lbl101
                    var27_28 = CarverDriver.TL_OPS.get();
                    var31_33 = ChunkGenNative.carveApply(var8_6, var1_1, var2_2, CarverDriver.SEED, (int[])var24_23 /* !! */ , var21_19, (short[])var23_22, var27_28, var28_29 = CarverDriver.TL_MARKS.get(), CrusstyChunkGenerator.carveSwapReady());
                    if (var31_33 != -2147483648) break block20;
                    CarverStats.DECLINED.incrementAndGet();
                    CrusstyChunkGenerator.decoRelease(var7_5);
                    GenStats.recordCarver(System.nanoTime() - var3_3, var1_1, var2_2);
                    return;
                }
                var29_30 = var31_33 >>> 12;
                var30_32 = var31_33 & 4095;
                CarverStats.CARVE.addAndGet(System.nanoTime() - var25_25);
                CarverStats.OPS.addAndGet(0L);
                ** GOTO lbl120
lbl101:
                // 1 sources

                var31_33 = ChunkGenNative.carve(var8_6, var1_1, var2_2, CarverDriver.SEED, (int[])var24_23 /* !! */ , var21_19, (short[])var23_22);
                if (var31_33 != -2147483648) break block21;
                CarverStats.DECLINED.incrementAndGet();
                CrusstyChunkGenerator.decoRelease(var7_5);
                GenStats.recordCarver(System.nanoTime() - var3_3, var1_1, var2_2);
                return;
            }
            try {
                try {
                    CarverStats.CARVE.addAndGet(System.nanoTime() - var25_25);
                    var32_35 = System.nanoTime();
                    var27_28 = new long[var31_33];
                    var29_30 = var31_33 > 0 ? ChunkGenNative.carveOps(var8_6, var27_28) : 0;
                    var28_29 = new long[1024];
                    var30_32 = ChunkGenNative.carveMarks(var8_6, var28_29);
                    CarverStats.OPS.addAndGet(System.nanoTime() - var32_35);
lbl120:
                    // 2 sources

                    var31_34 = System.nanoTime();
                    var33_36 = CarverDriver.STATES_BY_ID;
                    var34_37 = null;
                    for (var35_38 = 0; var35_38 < var29_30; ++var35_38) {
                        var36_39 = var27_28[var35_38];
                        if (var36_39 < 0L) {
                            var38_40 = (int)(var36_39 >>> 24 & 65535L);
                            var39_41 = (short)(var36_39 & 65535L);
                            if (var38_40 < 0 || var38_40 >= var13_10 || (var40_42 = var0.getSection(var38_40)) == null || !CrusstyChunkGenerator.carveSwapUniform(var40_42, var39_41)) continue;
                            if (var34_37 == null) {
                                var34_37 = new boolean[var13_10];
                            }
                            var34_37[var38_40] = true;
                            continue;
                        }
                        var38_40 = (int)(var36_39 >>> 16);
                        var39_41 = (short)(var36_39 & 65535L);
                        var40_43 = var38_40 >>> 12;
                        if (var34_37 != null && var34_37[var40_43] != false) continue;
                        var41_44 = var38_40 & 4095;
                        var42_45 = var41_44 >> 8;
                        var43_46 = var41_44 & 255;
                        var44_47 = var43_46 & 15;
                        var45_48 = var43_46 >> 4;
                        v0 = var46_49 = var39_41 >= 0 && var39_41 < var33_36.length ? var33_36[var39_41] : null;
                        if (var46_49 == null || var40_43 >= var13_10) continue;
                        var47_50 = var0.getSection(var40_43);
                        try {
                            var48_51 = CarverDriver.MH_SEC_SET.invoke(var47_50, var44_47, var42_45, var45_48, (BlockState)var46_49, false);
                            CarverStats.OPS_APPLIED.incrementAndGet();
                            if (var48_51 != null) continue;
                        }
                        catch (Throwable var48_52) {
                            CarverStats.APPLY_FAILED.incrementAndGet();
                            throw new RuntimeException(var48_52);
                        }
                    }
                    if (var30_32 > 0) {
                        CarverDriver.markPositions(var0, var28_29, var30_32);
                    }
                    CarverStats.APPLY.addAndGet(System.nanoTime() - var31_34);
                }
                catch (Throwable var12_9) {
                    CarverDriver.LOG.warning("carver driver failed: " + String.valueOf(var12_9));
                }
            }
            catch (Throwable var49_53) {
                throw var49_53;
            }
            finally {
                CrusstyChunkGenerator.decoRelease(var7_5);
                GenStats.recordCarver(System.nanoTime() - var3_3, var1_1, var2_2);
            }
        }
    }

    private static short idOf(Object object) {
        Short s = ID_OF.get(object);
        return s == null ? (short)1 : s;
    }

    private static void markPositions(ChunkAccess chunkAccess, long[] lArray, int n) throws Exception {
        if (!markBroken) {
            try {
                if (markMethod == null) {
                    Class<?> clazz = Class.forName("net.minecraft.core.BlockPos");
                    markMethod = chunkAccess.getClass().getMethod("markPosForPostProcessing", clazz);
                    markMethod.setAccessible(true);
                    blockPosCtor = Class.forName("net.minecraft.core.BlockPos").getConstructor(Integer.TYPE, Integer.TYPE, Integer.TYPE);
                }
                for (int i = 0; i < n; ++i) {
                    long l = lArray[i];
                    int n2 = (int)(l >> 38);
                    int n3 = (int)(l << 52 >> 52);
                    int n4 = (int)(l << 26 >> 38);
                    Object t = ((Constructor)blockPosCtor).newInstance(n2, n3, n4);
                    markMethod.invoke((Object)chunkAccess, t);
                }
            }
            catch (Throwable throwable) {
                markBroken = true;
                LOG.warning("carver mark bridge unavailable: " + String.valueOf(throwable));
            }
        }
    }

    static {
        CARVER_FUSE = !"0".equals(System.getenv("CRUS_CARVER_FUSE"));
        TL_OPS = ThreadLocal.withInitial(() -> new long[98304]);
        TL_MARKS = ThreadLocal.withInitial(() -> new long[1024]);
        try {
            F_STORAGE = PalettedContainer.Data.class.getDeclaredField("storage");
            F_STORAGE.setAccessible(true);
            F_PALETTE = PalettedContainer.Data.class.getDeclaredField("palette");
            F_PALETTE.setAccessible(true);
            Class<?> clazz = Class.forName("net.minecraft.world.level.chunk.PalettedContainer");
            M_GET_AND_SET = clazz.getMethod("getAndSetUnchecked", Integer.TYPE, Integer.TYPE, Integer.TYPE, Object.class);
            Class<?> clazz2 = Class.forName("net.minecraft.world.level.chunk.LevelChunkSection");
            M_RECOUNT = clazz2.getDeclaredMethod("recalcBlockCounts", new Class[0]);
            M_RECOUNT.setAccessible(true);
            M_SEC_SET = clazz2.getDeclaredMethod("setBlockState", Integer.TYPE, Integer.TYPE, Integer.TYPE, Class.forName("net.minecraft.world.level.block.state.BlockState"), Boolean.TYPE);
            M_SEC_SET.setAccessible(true);
            MH_SEC_SET = MethodHandles.lookup().unreflect(M_SEC_SET);
        }
        catch (Throwable throwable) {
            throw new ExceptionInInitializerError(throwable);
        }
    }
}

