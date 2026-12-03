package com.planeta.crussty;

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
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainer.Data;
import org.bukkit.World;

public final class CarverDriver {
   private static final Logger LOG = Logger.getLogger("CrusstyGen");
   private static volatile boolean ACTIVE = false;
   private static volatile long SEED;
   private static final boolean CARVER_FUSE = !"0".equals(System.getenv("CRUS_CARVER_FUSE"));
   private static final ThreadLocal<long[]> TL_OPS = ThreadLocal.withInitial(() -> new long[98304]);
   private static final ThreadLocal<long[]> TL_MARKS = ThreadLocal.withInitial(() -> new long[1024]);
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

   public static void setup(World var0, long var1) throws Exception {
      Object[] var3 = CrusstyChunkGenerator.bulkStatesById();
      if (var3 != null && var3.length >= 22) {
         STATES_BY_ID = var3;
         AIR_STATE = var3[0];
         WATER_STATE = var3[3];
         LAVA_STATE = var3[17];
         ID_OF = new IdentityHashMap<>();

         for (short var4 = 0; var4 < var3.length; var4++) {
            if (var3[var4] != null) {
               ID_OF.put(var3[var4], var4);
            }
         }

         SEED = var1;
         ACTIVE = true;
         LOG.info("native carvers active (CRUS_NATIVE_CARVERS=1, generateCaves hook)");
      } else {
         throw new IllegalStateException("bulk states table unavailable (bulk layout must init first)");
      }
   }

   public static boolean active() {
      return ACTIVE;
   }

   public static void carveNative(ChunkAccess var0, int var1, int var2) {
      if (ACTIVE) {
         long var3 = System.nanoTime();
         long var5 = System.nanoTime();
         ReentrantLock[] var7 = new ReentrantLock[1];
         long var8 = CrusstyChunkGenerator.decoAcquire(var7);
         CarverStats.ACQ.addAndGet(System.nanoTime() - var5);
         if (var8 != 0L) {
            long var10 = System.nanoTime();

            try {
               try {
                  int var12 = var0.getMinSectionY();
                  int var13 = var0.getSectionsCount();
                  int[] var14 = new int[24];
                  int[] var15 = new int[24];
                  int[] var16 = new int[24];
                  ArrayList<long[]> var17 = new ArrayList<>();
                  ArrayList<short[]> var18 = new ArrayList<>();
                  int var19 = 0;
                  int var20 = 0;

                  for (int var21 = 0; var21 < 24; var21++) {
                     if (var21 >= var13) {
                        var14[var21] = -1;
                        var15[var21] = var19;
                        var16[var21] = var20;
                     } else {
                        LevelChunkSection var22 = var0.getSection(var21);
                        if (var22 != null && !var22.hasOnlyAir()) {
                           PalettedContainer var23 = var22.getStates();
                           Data var24 = var23.data;
                           BitStorage var25 = (BitStorage)F_STORAGE.get(var24);
                           Palette var26 = (Palette)F_PALETTE.get(var24);
                           int var27 = var25.getBits();
                           var14[var21] = var27;
                           if (var27 == 0) {
                              var15[var21] = var19;
                              var16[var21] = var20;
                              var18.add(new short[]{idOf(var26.valueFor(0))});
                              var20++;
                           } else {
                              long[] var28 = var25.getRaw();
                              int var29 = var26.getSize();
                              short[] var30 = new short[var29];

                              for (int var31 = 0; var31 < var29; var31++) {
                                 var30[var31] = idOf(var26.valueFor(var31));
                              }

                              var15[var21] = var19;
                              var16[var21] = var20;
                              var17.add(var28);
                              var19 += var28.length;
                              var18.add(var30);
                              var20 += var29;
                           }
                        } else {
                           var14[var21] = 0;
                           var15[var21] = var19;
                           var16[var21] = var20;
                           var18.add(new short[]{0});
                           var20++;
                        }
                     }
                  }

                  long[] var56 = new long[var19];
                  int var57 = 0;

                  for (long[] var61 : var17) {
                     System.arraycopy(var61, 0, var56, var57, var61.length);
                     var57 += var61.length;
                  }

                  short[] var60 = new short[var20];
                  var57 = 0;

                  for (short[] var64 : var18) {
                     System.arraycopy(var64, 0, var60, var57, var64.length);
                     var57 += var64.length;
                  }

                  int[] var63 = new int[72];
                  System.arraycopy(var14, 0, var63, 0, 24);
                  System.arraycopy(var15, 0, var63, 24, 24);
                  System.arraycopy(var16, 0, var63, 48, 24);
                  CarverStats.PACK.addAndGet(System.nanoTime() - var10);
                  CarverStats.N.incrementAndGet();
                  long var65 = System.nanoTime();
                  long[] var66;
                  long[] var67;
                  int var68;
                  int var69;
                  if (CARVER_FUSE) {
                     var66 = TL_OPS.get();
                     var67 = TL_MARKS.get();
                     int var70 = ChunkGenNative.carveApply(var8, var1, var2, SEED, var63, var56, var60, var66, var67, CrusstyChunkGenerator.carveSwapReady());
                     if (var70 == Integer.MIN_VALUE) {
                        CarverStats.DECLINED.incrementAndGet();
                        return;
                     }

                     var68 = var70 >>> 12;
                     var69 = var70 & 4095;
                     CarverStats.CARVE.addAndGet(System.nanoTime() - var65);
                     CarverStats.OPS.addAndGet(0L);
                  } else {
                     int var71 = ChunkGenNative.carve(var8, var1, var2, SEED, var63, var56, var60);
                     if (var71 == Integer.MIN_VALUE) {
                        CarverStats.DECLINED.incrementAndGet();
                        return;
                     }

                     CarverStats.CARVE.addAndGet(System.nanoTime() - var65);
                     long var32 = System.nanoTime();
                     var66 = new long[var71];
                     var68 = var71 > 0 ? ChunkGenNative.carveOps(var8, var66) : 0;
                     var67 = new long[1024];
                     var69 = ChunkGenNative.carveMarks(var8, var67);
                     CarverStats.OPS.addAndGet(System.nanoTime() - var32);
                  }

                  long var72 = System.nanoTime();
                  Object[] var33 = STATES_BY_ID;
                  boolean[] var34 = null;

                  for (int var35 = 0; var35 < var68; var35++) {
                     long var36 = var66[var35];
                     if (var36 < 0L) {
                        int var38 = (int)(var36 >>> 24 & 65535L);
                        short var39 = (short)(var36 & 65535L);
                        if (var38 >= 0 && var38 < var13) {
                           LevelChunkSection var40 = var0.getSection(var38);
                           if (var40 != null && CrusstyChunkGenerator.carveSwapUniform(var40, var39)) {
                              if (var34 == null) {
                                 var34 = new boolean[var13];
                              }

                              var34[var38] = true;
                           }
                        }
                     } else {
                        int var73 = (int)(var36 >>> 16);
                        short var74 = (short)(var36 & 65535L);
                        int var75 = var73 >>> 12;
                        if (var34 == null || !var34[var75]) {
                           int var41 = var73 & 4095;
                           int var42 = var41 >> 8;
                           int var43 = var41 & 0xFF;
                           int var44 = var43 & 15;
                           int var45 = var43 >> 4;
                           Object var46 = var74 >= 0 && var74 < var33.length ? var33[var74] : null;
                           if (var46 != null && var75 < var13) {
                              LevelChunkSection var47 = var0.getSection(var75);

                              try {
                                 Object var48 = (Object)MH_SEC_SET.invoke(
                                    (LevelChunkSection)var47, (int)var44, (int)var42, (int)var45, (BlockState)((BlockState)var46), (boolean)false
                                 );
                                 CarverStats.OPS_APPLIED.incrementAndGet();
                                 if (var48 == null) {
                                 }
                              } catch (Throwable var53) {
                                 CarverStats.APPLY_FAILED.incrementAndGet();
                                 throw new RuntimeException(var53);
                              }
                           }
                        }
                     }
                  }

                  if (var69 > 0) {
                     markPositions(var0, var67, var69);
                  }

                  CarverStats.APPLY.addAndGet(System.nanoTime() - var72);
               } catch (Throwable var54) {
                  LOG.warning("carver driver failed: " + var54);
               }
            } finally {
               CrusstyChunkGenerator.decoRelease(var7);
               GenStats.recordCarver(System.nanoTime() - var3, var1, var2);
            }
         }
      }
   }

   private static short idOf(Object var0) {
      Short var1 = ID_OF.get(var0);
      return var1 == null ? 1 : var1;
   }

   private static void markPositions(ChunkAccess var0, long[] var1, int var2) throws Exception {
      if (!markBroken) {
         try {
            if (markMethod == null) {
               Class var3 = Class.forName("net.minecraft.core.BlockPos");
               markMethod = var0.getClass().getMethod("markPosForPostProcessing", var3);
               markMethod.setAccessible(true);
               blockPosCtor = Class.forName("net.minecraft.core.BlockPos").getConstructor(int.class, int.class, int.class);
            }

            for (int var11 = 0; var11 < var2; var11++) {
               long var4 = var1[var11];
               int var6 = (int)(var4 >> 38);
               int var7 = (int)(var4 << 52 >> 52);
               int var8 = (int)(var4 << 26 >> 38);
               Object var9 = ((Constructor)blockPosCtor).newInstance(var6, var7, var8);
               markMethod.invoke(var0, var9);
            }
         } catch (Throwable var10) {
            markBroken = true;
            LOG.warning("carver mark bridge unavailable: " + var10);
         }
      }
   }

   static {
      try {
         F_STORAGE = Data.class.getDeclaredField("storage");
         F_STORAGE.setAccessible(true);
         F_PALETTE = Data.class.getDeclaredField("palette");
         F_PALETTE.setAccessible(true);
         Class var0 = Class.forName("net.minecraft.world.level.chunk.PalettedContainer");
         M_GET_AND_SET = var0.getMethod("getAndSetUnchecked", int.class, int.class, int.class, Object.class);
         Class var1 = Class.forName("net.minecraft.world.level.chunk.LevelChunkSection");
         M_RECOUNT = var1.getDeclaredMethod("recalcBlockCounts");
         M_RECOUNT.setAccessible(true);
         M_SEC_SET = var1.getDeclaredMethod(
            "setBlockState", int.class, int.class, int.class, Class.forName("net.minecraft.world.level.block.state.BlockState"), boolean.class
         );
         M_SEC_SET.setAccessible(true);
         MH_SEC_SET = MethodHandles.lookup().unreflect(M_SEC_SET);
      } catch (Throwable var2) {
         throw new ExceptionInInitializerError(var2);
      }
   }
}
