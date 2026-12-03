package com.planeta.crussty;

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
import net.minecraft.core.Holder.Reference;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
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

   public static synchronized void setup(World var0, String[] var1, String[][] var2) {
      if (!ON && !SWAPPED) {
         try {
            if (UNSAFE == null) {
               throw new IllegalStateException("sun.misc.Unsafe unavailable");
            }

            if (var2 == null) {
               throw new IllegalStateException("native plan is null (no deco engine)");
            }

            DecoDriver.setupOreTables(var0, var1);
            initReflection();
            int var3 = swapFeatures(var2);
            SWAPPED = true;
            ON = true;
            LOG.warning("ore hook ACTIVE: " + var3 + " ore features -> CrusstyOreFeature (native expansion inside vanilla decorate; CRUS_NATIVE_ORE=1)");
         } catch (Throwable var4) {
            LOG.warning("ore hook setup failed (vanilla ores stay): " + var4);
         }
      }
   }

   private static void initReflection() throws Exception {
      if (F_WGR_SOURCE == null) {
         Field var0 = WorldgenRandom.class.getDeclaredField("randomSource");
         var0.setAccessible(true);
         Field var1 = XoroshiroRandomSource.class.getDeclaredField("randomNumberGenerator");
         var1.setAccessible(true);
         Field var2 = Xoroshiro128PlusPlus.class.getDeclaredField("seedLo");
         var2.setAccessible(true);
         Field var3 = Xoroshiro128PlusPlus.class.getDeclaredField("seedHi");
         var3.setAccessible(true);
         F_WGR_SOURCE = var0;
         F_XORO_ENGINE = var1;
         F_ENGINE_LO = var2;
         F_ENGINE_HI = var3;
      }
   }

   static long[] engineState(RandomSource var0) {
      try {
         RandomSource var1 = var0;
         if (var0 instanceof WorldgenRandom var2) {
            Object var3 = F_WGR_SOURCE.get(var2);
            if (!(var3 instanceof RandomSource)) {
               return null;
            }

            var1 = (RandomSource)var3;
         }

         if (var1 instanceof XoroshiroRandomSource var5) {
            Object var6 = F_XORO_ENGINE.get(var5);
            return var6 == null ? null : new long[]{(Long)F_ENGINE_LO.get(var6), (Long)F_ENGINE_HI.get(var6)};
         } else {
            return null;
         }
      } catch (Throwable var4) {
         return null;
      }
   }

   private static int swapFeatures(String[][] var0) throws Exception {
      Field var1 = Reference.class.getDeclaredField("value");
      long var2 = UNSAFE.objectFieldOffset(var1);
      Registry var4 = registryAccess().lookupOrThrow(Registries.PLACED_FEATURE);
      HashSet<Object> var5 = new HashSet<>();
      int var6 = 0;

      for (String[] var10 : var0) {
         if (var10 != null) {
            for (String var14 : var10) {
               if (var14 != null && !var14.isEmpty()) {
                  Optional var15 = var4.get(Identifier.parse(var14));
                  if (!var15.isEmpty()) {
                     PlacedFeature var16 = (PlacedFeature)((Reference)var15.get()).value();

                     Holder var17;
                     try {
                        var17 = var16.feature();
                     } catch (Throwable var21) {
                        continue;
                     }

                     if (var17 instanceof Reference var18 && var5.add(var18) && var18.value() instanceof AbstractOreFeature var19) {
                        String var22 = ((java.util.Optional<?>)var18.unwrapKey()).map(var0x -> ((net.minecraft.resources.ResourceKey<?>)var0x).identifier().toString()).orElse(null);
                        if (var22 != null) {
                           UNSAFE.putObject(var17, var2, new CrusstyOreFeature(var22, var19));
                           var6++;
                        }
                     }
                  }
               }
            }
         }
      }

      return var6;
   }

   private static RegistryAccess registryAccess() throws Exception {
      World var0 = (World)Bukkit.getWorlds().get(0);
      Object var1 = var0.getClass().getMethod("getHandle").invoke(var0);
      return ((ServerLevel)var1).registryAccess();
   }

   static Boolean place(
      String var0, int var1, float var2, String[] var3, String[] var4, WorldGenLevel var5, ChunkGenerator var6, RandomSource var7, BlockPos var8
   ) {
      DecoDriver var9 = DecoDriver.oreBridge();
      if (var9 == null || !ON) {
         return null;
      } else if (var5 instanceof WorldGenRegion var10) {
         long[] var11 = engineState(var7);
         if (var11 == null) {
            return fallback(var0, "rng");
         } else {
            boolean var12 = (AUDIT_NAME.isEmpty() ? TRACE_LEFT.getAndDecrement() > 0 : var0.contains(AUDIT_NAME)) && AUDIT_BUDGET.getAndDecrement() > 0;
            ArrayList<String> var13 = var12 ? new ArrayList<>() : null;
            if (var12) {
               var9.hookRegion(var10);

               try {
                  traceShadow(var0, var1, var2, var3, var4, var8, var11, var9, var10, var13);
               } catch (Throwable var46) {
                  LOG.warning("ore-shadow failed: " + var46);
               } finally {
                  var9.hookRegion(null);
               }
            }

            ReentrantLock[] var14 = new ReentrantLock[1];
            long var15 = CrusstyChunkGenerator.decoAcquire(var14);
            if (var15 == 0L) {
               return fallback(var0, "ctx");
            } else {
               Boolean var26;
               try {
                  ChunkPos var17 = var10.getCenter();
                  int var18 = var17.x();
                  int var19 = var17.z();
                  int var20 = var18 << 4;
                  int var21 = var19 << 4;
                  long[] var22 = LAST_CHUNK.get();
                  if (var22 == null) {
                     var22 = new long[3];
                     LAST_CHUNK.set(var22);
                  }

                  boolean var23 = var22[2] == 0L || var22[0] != var18 || var22[1] != var19;
                  if (var23) {
                     if (AUDIT_BUDGET.get() > 0) {
                        TRACE_LEFT.set(2);
                     }

                     long var24 = 0L;

                     try {
                        var24 = BiomeManager.obfuscateSeed(var10.getSeed());
                     } catch (Throwable var45) {
                     }

                     ChunkGenNative.decoChunkBegin(var15, var18, var19, var10.getMinSectionY(), var24);
                     var22[0] = var18;
                     var22[1] = var19;
                     var22[2] = 1L;
                  }

                  int[] var49 = OPS.get();
                  if (var49 == null) {
                     var49 = new int[393216];
                     OPS.set(var49);
                  }

                  var9.hookRegion(var10);

                  int var25;
                  try {
                     var25 = ChunkGenNative.oreRunConfigured(
                        var15, var11[0], var11[1], var20, var10.getMinY(), var21, var10.getMaxY(), var8.getX(), var8.getY(), var8.getZ(), var0, var9, var49
                     );
                  } finally {
                     var9.hookRegion(null);
                  }

                  if (var25 >= 0) {
                     if (var12) {
                        LOG.warning("[audit-ctx] c=" + var18 + "," + var19 + " h=" + var15);

                        for (String var27 : var13) {
                           LOG.warning("[audit-vanilla] " + var27);
                        }

                        for (int var51 = 0; var51 < var25; var51++) {
                           LOG.warning(
                              "[audit-native] "
                                 + (var49[var51 * 6] + var20)
                                 + " "
                                 + var49[var51 * 6 + 1]
                                 + " "
                                 + (var49[var51 * 6 + 2] + var21)
                                 + " "
                                 + DecoDriver.stateAt(var49[var51 * 6 + 3])
                           );
                        }

                        LOG.warning("[audit-end] c=" + var18 + "," + var19 + " h=" + var15 + " native_ops=" + var25 + " vanilla_cells=" + var13.size());
                     }

                     int var52 = 0;

                     for (int var53 = 0; var53 < var25; var53++) {
                        if (DecoDriver.applyOpStatic(var10, var20, var21, var49, var53 * 6)) {
                           var52++;
                        }
                     }

                     RUNS.increment();
                     OPS_APPLIED.add(var52);
                     rateLog();
                     return Boolean.TRUE;
                  }

                  var26 = fallback(var0, "native" + var25);
               } finally {
                  CrusstyChunkGenerator.decoRelease(var14);
               }

               return var26;
            }
         }
      } else {
         return fallback(var0, "level");
      }
   }

   private static Boolean fallback(String var0, String var1) {
      FALLBACKS.increment();
      if (FALLBACKS.sum() <= 8L) {
         LOG.warning("ore hook fallback (" + var1 + ") feature=" + var0 + " -> vanilla OreFeature (bit-exact)");
      }

      return null;
   }

   private static long draw(long[] var0) {
      long var1 = var0[0];
      long var3 = var0[1];
      long var5 = Long.rotateLeft(var1 + var3, 17) + var1;
      var3 ^= var1;
      var0[0] = Long.rotateLeft(var1, 49) ^ var3 ^ var3 << 21;
      var0[1] = Long.rotateLeft(var3, 28);
      return var5;
   }

   private static int nextBits(long[] var0, int var1) {
      return (int)(draw(var0) >>> 64 - var1);
   }

   private static int nextIntB(long[] var0, int var1) {
      if ((var1 & -var1) == var1) {
         return (int)((long)var1 * nextBits(var0, 31) >> 31);
      } else {
         int var2;
         int var3;
         do {
            var2 = nextBits(var0, 31);
            var3 = var2 % var1;
         } while (var2 - var3 + (var1 - 1) < 0);

         return var3;
      }
   }

   private static float nextF32(long[] var0) {
      return nextBits(var0, 24) * 5.9604645E-8F;
   }

   private static double nextF64(long[] var0) {
      long var1 = ((long)nextBits(var0, 26) << 27) + nextBits(var0, 27);
      return (float)var1 * 1.110223E-16F;
   }

   private static void traceShadow(
      String var0, int var1, float var2, String[] var3, String[] var4, BlockPos var5, long[] var6, DecoDriver var7, WorldGenRegion var8, ArrayList<String> var9
   ) {
      long[] var10 = new long[]{var6[0], var6[1]};
      float var11 = nextF32(var10) * (float) Math.PI;
      float var12 = var1 / 8.0F;
      int var13 = Mth.ceil((var1 / 16.0F * 2.0F + 1.0F) / 2.0F);
      double var14 = var5.getX() + Math.sin(var11) * var12;
      double var16 = var5.getX() - Math.sin(var11) * var12;
      double var18 = var5.getZ() + Math.cos(var11) * var12;
      double var20 = var5.getZ() - Math.cos(var11) * var12;
      double var22 = var5.getY() + nextIntB(var10, 3) - 2;
      double var24 = var5.getY() + nextIntB(var10, 3) - 2;
      int var26 = var5.getX() - Mth.ceil(var12) - var13;
      int var27 = var5.getY() - 2 - var13;
      int var28 = var5.getZ() - Mth.ceil(var12) - var13;
      int var29 = 2 * (Mth.ceil(var12) + var13);
      int var30 = 2 * (2 + var13);
      var9.add(
         "hdr "
            + var0
            + " o=("
            + var5.getX()
            + ","
            + var5.getY()
            + ","
            + var5.getZ()
            + ") size="
            + var1
            + " disc="
            + var2
            + " st=("
            + var6[0]
            + ","
            + var6[1]
            + ") f="
            + var11
            + " box=("
            + var26
            + ","
            + var27
            + ","
            + var28
            + ") w="
            + var29
            + " h="
            + var30
      );
      boolean var31 = false;

      label204:
      for (int var32 = var26; var32 <= var26 + var29; var32++) {
         for (int var33 = var28; var33 <= var28 + var29; var33++) {
            if (var27 <= var7.height(2, var32, var33)) {
               var31 = true;
               break label204;
            }
         }
      }

      if (!var31) {
         var9.add("gate=false");
      } else {
         double[] var65 = new double[var1];
         double[] var66 = new double[var1];
         double[] var34 = new double[var1];
         double[] var35 = new double[var1];

         for (int var36 = 0; var36 < var1; var36++) {
            float var37 = (float)var36 / var1;
            var65[var36] = Mth.lerp(var37, var14, var16);
            var66[var36] = Mth.lerp(var37, var22, var24);
            var34[var36] = Mth.lerp(var37, var18, var20);
            double var38 = nextF64(var10) * var1 / 16.0;
            float var40 = Mth.sin((float) Math.PI * var37);
            var35[var36] = ((var40 + 1.0F) * var38 + 1.0) / 2.0;
         }

         for (int var67 = 0; var67 < var1 - 1; var67++) {
            if (!(var35[var67] <= 0.0)) {
               for (int var69 = var67 + 1; var69 < var1; var69++) {
                  if (!(var35[var69] <= 0.0)) {
                     double var71 = var35[var67] - var35[var69];
                     if (var71 * var71
                        > (var65[var67] - var65[var69]) * (var65[var67] - var65[var69])
                           + (var66[var67] - var66[var69]) * (var66[var67] - var66[var69])
                           + (var34[var67] - var34[var69]) * (var34[var67] - var34[var69])) {
                        if (var71 > 0.0) {
                           var35[var69] = -1.0;
                        } else {
                           var35[var67] = -1.0;
                        }
                     }
                  }
               }
            }
         }

         HashSet var68 = new HashSet();
         int var70 = var8.getCenter().x() << 4;
         int var72 = var8.getCenter().z() << 4;

         for (int var39 = 0; var39 < var1; var39++) {
            double var73 = var35[var39];
            if (!(var73 < 0.0)) {
               int var42 = Math.max((int)Math.floor(var65[var39] - var73), var26);
               int var43 = Math.max((int)Math.floor(var66[var39] - var73), var27);
               int var44 = Math.max((int)Math.floor(var34[var39] - var73), var28);
               int var45 = Math.max((int)Math.floor(var65[var39] + var73), var42);
               int var46 = Math.max((int)Math.floor(var66[var39] + var73), var43);
               int var47 = Math.max((int)Math.floor(var34[var39] + var73), var44);

               for (int var48 = var42; var48 <= var45; var48++) {
                  double var49 = (var48 + 0.5 - var65[var39]) / var73;
                  if (var49 * var49 < 1.0) {
                     for (int var51 = var43; var51 <= var46; var51++) {
                        double var52 = (var51 + 0.5 - var66[var39]) / var73;
                        if (var49 * var49 + var52 * var52 < 1.0) {
                           for (int var54 = var44; var54 <= var47; var54++) {
                              double var55 = (var54 + 0.5 - var34[var39]) / var73;
                              if (var49 * var49 + var52 * var52 + var55 * var55 < 1.0) {
                                 long var57 = var48 - var26 + (long)(var51 - var27) * var29 + (long)(var54 - var28) * var29 * var30;
                                 if (var68.add(var57)) {
                                    if (var48 >= var70 - 16 && var48 <= var70 + 47 && var54 >= var72 - 16 && var54 <= var72 + 47) {
                                       if (var51 >= var8.getMinY() && var51 <= var8.getMaxY()) {
                                          boolean var59 = false;

                                          for (int var60 = 0; var60 < var3.length && !var59; var60++) {
                                             String var61 = var3[var60];
                                             boolean var62 = var61.startsWith("minecraft:") ? var7.tagIs(var48, var51, var54, var61) : false;
                                             if (!var62) {
                                                var9.add(
                                                   "vc "
                                                      + var48
                                                      + " "
                                                      + var51
                                                      + " "
                                                      + var54
                                                      + " t"
                                                      + var60
                                                      + " tag=false read="
                                                      + var7.stateFull(var48, var51, var54)
                                                );
                                             } else {
                                                boolean var63;
                                                if (var2 <= 0.0F) {
                                                   var63 = true;
                                                } else if (var2 >= 1.0F) {
                                                   var63 = false;
                                                } else {
                                                   var63 = nextF32(var10) < var2;
                                                }

                                                if (var63) {
                                                   var59 = true;
                                                } else {
                                                   boolean var64 = var7.isAir(var48 + 1, var51, var54)
                                                      || var7.isAir(var48 - 1, var51, var54)
                                                      || var7.isAir(var48, var51 + 1, var54)
                                                      || var7.isAir(var48, var51 - 1, var54)
                                                      || var7.isAir(var48, var51, var54 + 1)
                                                      || var7.isAir(var48, var51, var54 - 1);
                                                   var59 = !var64;
                                                   if (var64) {
                                                      var9.add("vc " + var48 + " " + var51 + " " + var54 + " t" + var60 + " air=true");
                                                   }
                                                }

                                                if (var59) {
                                                   var9.add("vw " + var48 + " " + var51 + " " + var54 + " t" + var60);
                                                }
                                             }
                                          }
                                       } else {
                                          var9.add("vw " + var48 + " " + var51 + " " + var54 + " outside-height");
                                       }
                                    } else {
                                       var9.add("vw " + var48 + " " + var51 + " " + var54 + " out-of-region");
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

   private static void rateLog() {
      long var0 = RUNS.sum();
      if ((var0 & 4095L) == 0L) {
         long var2 = System.currentTimeMillis();
         if (var2 - LAST_LOG_MS > 20000L) {
            LAST_LOG_MS = var2;
            LOG.warning("ore hook: runs=" + var0 + " ops=" + OPS_APPLIED.sum() + " fallbacks=" + FALLBACKS.sum());
         }
      }
   }

   static {
      Unsafe var0 = null;

      try {
         Field var1 = Unsafe.class.getDeclaredField("theUnsafe");
         var1.setAccessible(true);
         var0 = (Unsafe)var1.get(null);
      } catch (Throwable var2) {
      }

      UNSAFE = var0;
      OPS = new ThreadLocal<>();
      LAST_CHUNK = new ThreadLocal<>();
      RUNS = new LongAdder();
      OPS_APPLIED = new LongAdder();
      FALLBACKS = new LongAdder();
      LAST_LOG_MS = 0L;
      TRACE_LEFT = new AtomicInteger(2);
      AUDIT_BUDGET = new AtomicInteger(60);
      AUDIT_NAME = System.getenv().getOrDefault("CRUS_ORE_AUDIT_NAME", "ore_coal");
   }
}
