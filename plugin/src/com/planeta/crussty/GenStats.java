package com.planeta.crussty;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Material;

public final class GenStats {
   static final Material[] MATERIALS = new Material[]{
      Material.AIR,
      Material.STONE,
      Material.BEDROCK,
      Material.WATER,
      Material.GRASS_BLOCK,
      Material.DIRT,
      Material.DEEPSLATE,
      Material.SAND,
      Material.GRAVEL,
      Material.GRANITE,
      Material.DIORITE,
      Material.ANDESITE,
      Material.TUFF,
      Material.SANDSTONE,
      Material.CLAY,
      Material.POWDER_SNOW,
      Material.ICE,
      Material.LAVA,
      Material.COPPER_ORE,
      Material.RAW_COPPER_BLOCK,
      Material.DEEPSLATE_IRON_ORE,
      Material.RAW_IRON_BLOCK
   };
   private static final int RING = 4096;
   private static final long[] NANOS = new long[4096];
   private static final long[] NATIVE_NANOS = new long[4096];
   private static final AtomicLong COUNT = new AtomicLong();
   private static final AtomicLong TOTAL = new AtomicLong();
   static final AtomicLong NATIVE_TOTAL = new AtomicLong();
   static final AtomicLong LAYOUT_TOTAL = new AtomicLong();
   static final AtomicLong BEARD_TOTAL = new AtomicLong();
   static final AtomicLong MARKS_TOTAL = new AtomicLong();
   static final AtomicLong BIOME_TOTAL = new AtomicLong();
   static final AtomicLong BIOME_N = new AtomicLong();
   static final AtomicLong BIOME_CPU = new AtomicLong();
   private static volatile ThreadMXBean THREAD_MX;
   static final AtomicLong BULK_FILLED = new AtomicLong();
   static final AtomicLong BULK_MIXED = new AtomicLong();
   static final AtomicLong BULK_AIR = new AtomicLong();
   static final AtomicLong BULK_BROKEN_COUNT = new AtomicLong();
   static final AtomicLong MARKS_SEEN = new AtomicLong();
   static final AtomicLong MARKS_LANDED = new AtomicLong();
   static final AtomicLong LAY_SETUP_TOTAL = new AtomicLong();
   static final AtomicLong LAY_SEC_TOTAL = new AtomicLong();
   static final AtomicLong LAY_HMAP_TOTAL = new AtomicLong();
   static final AtomicLong LAY_VER_TOTAL = new AtomicLong();
   static final AtomicLong[] LAY_PATH_NS = new AtomicLong[]{new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong()};
   static final AtomicLong[] LAY_PATH_COUNT = new AtomicLong[]{new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong()};
   static final AtomicLong BRIDGE_NO_CHUNK = new AtomicLong();
   static final AtomicLong BRIDGE_ERROR = new AtomicLong();
   static final AtomicLong BEARD_PIECES = new AtomicLong();
   static final AtomicLong BEARD_CHUNKS = new AtomicLong();
   private static volatile int WIN_MIN_X;
   private static volatile int WIN_MIN_Z;
   private static volatile int WIN_N;
   private static final AtomicLong WIN_INSIDE = new AtomicLong();
   private static final AtomicLong WIN_TOTAL = new AtomicLong();
   private static final AtomicLong WIN_OUTSIDE = new AtomicLong();
   private static final AtomicLong WIN_OUTSIDE_NANOS = new AtomicLong();
   private static final AtomicLong WIN_NATIVE = new AtomicLong();
   private static final AtomicLong WIN_LAYOUT = new AtomicLong();
   private static final AtomicLong WIN_BEARD = new AtomicLong();
   private static final AtomicLong WIN_MARKS = new AtomicLong();
   private static final AtomicLong WIN_CARVER = new AtomicLong();
   private static volatile long WIN_T_FIRST;
   private static volatile long WIN_T_LAST;
   private static final AtomicLong WIN_DECO_INSIDE = new AtomicLong();
   private static volatile long WIN_DECO_FIRST;
   private static volatile long WIN_DECO_LAST;
   private static volatile long WIN_T_ARMED;
   private static final int WRING = 8192;
   private static final long[] W_START = new long[8192];
   private static final long[] W_WALL = new long[8192];
   private static final AtomicLong W_N = new AtomicLong();

   static long threadCpuNano() {
      ThreadMXBean var0 = THREAD_MX;
      if (var0 == null) {
         var0 = ManagementFactory.getThreadMXBean();
         THREAD_MX = var0;
      }

      return var0.isCurrentThreadCpuTimeSupported() ? var0.getCurrentThreadCpuTime() : 0L;
   }

   private GenStats() {
   }

   public static String winHistLine() {
      long var0 = WIN_T_ARMED;
      long var2 = W_N.get();
      if (var0 != 0L && var2 >= 2L) {
         int var4 = (int)Math.min(var2, 8192L);
         long[] var5 = new long[var4];
         System.arraycopy(W_START, 0, var5, 0, var4);
         Arrays.sort(var5);
         double var6 = (var5[0] - var0) / 1000000.0;
         double var8 = (var5[var4 - 1] - var5[0]) / 1000000.0;
         double[] var10 = new double[]{0.1, 0.25, 0.5, 0.75, 0.95, 1.0};
         StringBuilder var11 = new StringBuilder("winhist: ramp=")
            .append(String.format("%.0f", var6))
            .append("ms span=")
            .append(String.format("%.0f", var8))
            .append("ms at");

         for (double var15 : var10) {
            int var17 = (int)Math.min((long)(var4 - 1), Math.round(var15 * (var4 - 1)));
            var11.append(' ').append(String.format("%.0f", (var5[var17] - var5[0]) / 1000000.0));
         }

         int var23 = 0;
         int var24 = 0;
         int var25 = 0;
         int var26 = 0;
         int var16 = 0;
         int var27 = 0;
         double var18 = 0.0;

         for (int var20 = 1; var20 < var4; var20++) {
            double var21 = (var5[var20] - var5[var20 - 1]) / 1000000.0;
            if (var21 > var18) {
               var18 = var21;
            }

            if (var21 <= 5.0) {
               var23++;
            } else if (var21 <= 15.0) {
               var24++;
            } else if (var21 <= 30.0) {
               var25++;
            } else if (var21 <= 60.0) {
               var26++;
            } else if (var21 <= 120.0) {
               var16++;
            } else {
               var27++;
            }
         }

         var11.append(" maxGap=")
            .append(String.format("%.0f", var18))
            .append(" gaps[<=5=")
            .append(var23)
            .append(" 5-15=")
            .append(var24)
            .append(" 15-30=")
            .append(var25)
            .append(" 30-60=")
            .append(var26)
            .append(" 60-120=")
            .append(var16)
            .append(" >120=")
            .append(var27)
            .append(']');
         return var11.toString();
      } else {
         return "winhist: no window data (armed=" + (var0 != 0L) + " n=" + var2 + ")";
      }
   }

   static int[] windowRect() {
      int var0 = WIN_N;
      return var0 == 0 ? null : new int[]{WIN_MIN_X, WIN_MIN_Z, var0};
   }

   static void window(int var0, int var1, int var2) {
      WIN_MIN_X = var0;
      WIN_MIN_Z = var1;
      WIN_N = var2;
      DecoStats.diagLine("arm rect[" + var0 + "," + var1 + "," + var2 + "]");
      WIN_INSIDE.set(0L);
      WIN_TOTAL.set(0L);
      WIN_OUTSIDE.set(0L);
      WIN_OUTSIDE_NANOS.set(0L);
      WIN_NATIVE.set(0L);
      WIN_LAYOUT.set(0L);
      WIN_BEARD.set(0L);
      WIN_MARKS.set(0L);
      WIN_CARVER.set(0L);
      W_N.set(0L);
      WIN_T_FIRST = 0L;
      WIN_T_LAST = 0L;
      WIN_T_ARMED = System.nanoTime();
      WIN_DECO_INSIDE.set(0L);
      WIN_DECO_FIRST = 0L;
      WIN_DECO_LAST = 0L;
   }

   static long winInside() {
      return WIN_INSIDE.get();
   }

   static void noteDeco(int var0, int var1) {
      if (WIN_N != 0) {
         if (var0 >= WIN_MIN_X && var0 <= WIN_MIN_X + WIN_N && var1 >= WIN_MIN_Z && var1 <= WIN_MIN_Z + WIN_N) {
            long var2 = System.nanoTime();
            if (WIN_DECO_FIRST == 0L) {
               WIN_DECO_FIRST = var2;
            }

            WIN_DECO_LAST = var2;
            WIN_DECO_INSIDE.incrementAndGet();
         }
      }
   }

   static long winDecoInside() {
      return WIN_DECO_INSIDE.get();
   }

   static String windowSnapshot() {
      if (WIN_N == 0) {
         return "window: never armed";
      } else {
         long var0 = WIN_INSIDE.get();
         if (var0 == 0L) {
            return String.format("window[%d..%d,%d..%d] inside=0", WIN_MIN_X, WIN_MIN_X + WIN_N, WIN_MIN_Z, WIN_MIN_Z + WIN_N);
         } else {
            double var2 = (WIN_T_LAST - WIN_T_FIRST) / 1000000.0;
            double var4 = WIN_T_FIRST > 0L && WIN_T_ARMED > 0L ? (WIN_T_FIRST - WIN_T_ARMED) / 1000000.0 : 0.0;
            double var6 = 0.0;
            long var8 = 0L;
            long var10 = Math.min(W_N.get(), 8192L);
            if (var10 > 0L) {
               long[][] var12 = new long[(int)var10 * 2][2];

               for (int var13 = 0; var13 < var10; var13++) {
                  var12[2 * var13][0] = W_START[var13];
                  var12[2 * var13][1] = 1L;
                  var12[2 * var13 + 1][0] = W_START[var13] + W_WALL[var13];
                  var12[2 * var13 + 1][1] = -1L;
               }

               Arrays.sort(var12, (var0x, var1) -> var0x[0] != var1[0] ? Long.compare(var0x[0], var1[0]) : Long.compare(var1[1], var0x[1]));
               long var24 = 0L;
               long var15 = 0L;
               long var17 = 0L;

               for (long[] var22 : var12) {
                  if (var24 == 1L && var22[1] == -1L) {
                     var6 += (var22[0] - var15) / 1000000.0;
                  } else if (var24 == 0L && var22[1] == 1L) {
                     var15 = var22[0];
                  }

                  var24 += var22[1];
                  var17 = Math.max(var17, var24);
               }

               var8 = var17;
            }

            double var23 = var2 > 0.0 ? 100.0 * var6 / var2 : 0.0;
            double var14 = var0;
            double var16 = WIN_DECO_LAST > 0L && WIN_T_LAST > 0L ? (WIN_DECO_LAST - WIN_T_LAST) / 1000000.0 : 0.0;
            double var18 = WIN_DECO_LAST > 0L && WIN_T_FIRST > 0L ? (WIN_DECO_LAST - WIN_T_FIRST) / 1000000.0 / var0 : 0.0;
            return String.format(
               "window[%d..%d,%d..%d] inside=%d span=%.2fms ramp=%.0fms e2e=%.2fms/chunk gen=%.2f native=%.2f layout=%.2f beard=%.2f marks=%.2f carver=%.2f busy=%.1fms/chunk cover=%.1f%% maxconc=%d margin_fills=%d margin_fill_cpu=%.1fms/ch fill_skip=%d deco_inside=%d deco_tail=%.0fms e2e_deco=%.2f direct[hit=%d live=%d served=%d cache=%d]",
               WIN_MIN_X,
               WIN_MIN_X + WIN_N,
               WIN_MIN_Z,
               WIN_MIN_Z + WIN_N,
               var0,
               var2,
               var4,
               var2 / var0,
               WIN_TOTAL.get() / var14 / 1000000.0,
               WIN_NATIVE.get() / var14 / 1000000.0,
               WIN_LAYOUT.get() / var14 / 1000000.0,
               WIN_BEARD.get() / var14 / 1000000.0,
               WIN_MARKS.get() / var14 / 1000000.0,
               WIN_CARVER.get() / var14 / 1000000.0,
               var10 > 0L ? var6 / var10 : 0.0,
               var23,
               var8,
               WIN_OUTSIDE.get(),
               WIN_OUTSIDE_NANOS.get() / var0 / 1000000.0,
               CrusstyChunkGenerator.fillMarginSkipped(),
               WIN_DECO_INSIDE.get(),
               var16,
               var18,
               CrusstyChunkGenerator.DIRECT_HITS.get(),
               CrusstyChunkGenerator.DIRECT_LIVE.get(),
               CrusstyChunkGenerator.directServedSize(),
               CrusstyChunkGenerator.directCacheSize()
            );
         }
      }
   }

   static void reset() {
      COUNT.set(0L);
      TOTAL.set(0L);
      NATIVE_TOTAL.set(0L);
      LAYOUT_TOTAL.set(0L);
      BEARD_TOTAL.set(0L);
      MARKS_TOTAL.set(0L);
      BULK_FILLED.set(0L);
      BULK_MIXED.set(0L);
      BULK_AIR.set(0L);
      BULK_BROKEN_COUNT.set(0L);
      MARKS_SEEN.set(0L);
      MARKS_LANDED.set(0L);
      LAY_SETUP_TOTAL.set(0L);
      LAY_SEC_TOTAL.set(0L);
      LAY_HMAP_TOTAL.set(0L);
      LAY_VER_TOTAL.set(0L);

      for (AtomicLong var3 : LAY_PATH_NS) {
         var3.set(0L);
      }

      for (AtomicLong var7 : LAY_PATH_COUNT) {
         var7.set(0L);
      }

      BRIDGE_NO_CHUNK.set(0L);
      BRIDGE_ERROR.set(0L);
      BEARD_CHUNKS.set(0L);
      BEARD_PIECES.set(0L);
      Arrays.fill(NANOS, 0L);
      Arrays.fill(NATIVE_NANOS, 0L);
   }

   static void recordCarver(long var0, int var2, int var3) {
      if (WIN_N > 0 && var2 >= WIN_MIN_X && var2 <= WIN_MIN_X + WIN_N && var3 >= WIN_MIN_Z && var3 <= WIN_MIN_Z + WIN_N) {
         WIN_CARVER.addAndGet(var0);
      }
   }

   static void record(long var0, long var2, long var4, long var6, long var8, int var10, int var11) {
      long var12 = COUNT.getAndIncrement();
      NANOS[(int)(var12 % 4096L)] = var0;
      NATIVE_NANOS[(int)(var12 % 4096L)] = var2;
      TOTAL.addAndGet(var0);
      NATIVE_TOTAL.addAndGet(var2);
      LAYOUT_TOTAL.addAndGet(var4);
      BEARD_TOTAL.addAndGet(var6);
      MARKS_TOTAL.addAndGet(var8);
      if (WIN_N > 0 && var10 >= WIN_MIN_X && var10 <= WIN_MIN_X + WIN_N && var11 >= WIN_MIN_Z && var11 <= WIN_MIN_Z + WIN_N) {
         long var14 = System.nanoTime();
         if (WIN_T_FIRST == 0L) {
            WIN_T_FIRST = var14 - var0;
         }

         WIN_T_LAST = var14;
         WIN_INSIDE.incrementAndGet();
         WIN_TOTAL.addAndGet(var0);
         WIN_NATIVE.addAndGet(var2);
         WIN_LAYOUT.addAndGet(var4);
         WIN_BEARD.addAndGet(var6);
         WIN_MARKS.addAndGet(var8);
         long var16 = W_N.getAndIncrement();
         if (var16 < 8192L) {
            W_START[(int)var16] = var14 - var0;
            W_WALL[(int)var16] = var0;
         }
      } else if (WIN_N > 0) {
         WIN_OUTSIDE.incrementAndGet();
         WIN_OUTSIDE_NANOS.addAndGet(var0);
      }
   }

   static String snapshot() {
      long var0 = Math.min(COUNT.get(), 4096L);
      if (var0 == 0L) {
         return "no chunks generated yet";
      } else {
         long[] var2 = new long[(int)var0];
         System.arraycopy(NANOS, 0, var2, 0, (int)var0);
         Arrays.sort(var2);
         long var3 = var2[(int)(var0 / 2L)];
         long var5 = var2[(int)Math.min(var0 - 1L, (long)(var0 * 0.99))];
         long var7 = var2[0];
         long[] var9 = new long[(int)var0];
         System.arraycopy(NATIVE_NANOS, 0, var9, 0, (int)var0);
         Arrays.sort(var9);
         long var10 = var9[(int)var0 / 2];
         double var12 = TOTAL.get() / Math.max(1L, COUNT.get()) / 1000.0;
         long var14 = Math.max(1L, COUNT.get());
         String var16 = String.format(
            "chunks=%d  mean=%.1fus  min=%.1fus  p50=%.1fus  p99=%.1fus  max=%.1fus  [native=%.2fms nat_p50=%.2fms layout=%.2fms beard=%.2fms marks=%.2fms]  [lay setup=%.2f sec=%.2f hmap=%.2f verify=%.2f | uni=%.2f/%.1f lin=%.2f/%.1f glob=%.2f/%.1f pb=%.2f/%.2f]  [sections filled=%d mixed=%d air=%d v1fallback=%d bulk=%s]  swapfail=%s  marks_seen=%d marks_landed=%d bridge_no_chunk=%d bridge_err=%d beard_chunks=%d beard_pieces=%d",
            COUNT.get(),
            var12,
            var7 / 1000.0,
            var3 / 1000.0,
            var5 / 1000.0,
            var2[(int)(var0 - 1L)] / 1000.0,
            (double)NATIVE_TOTAL.get() / var14 / 1000000.0,
            var10 / 1000000.0,
            (double)LAYOUT_TOTAL.get() / var14 / 1000000.0,
            (double)BEARD_TOTAL.get() / var14 / 1000000.0,
            (double)MARKS_TOTAL.get() / var14 / 1000000.0,
            (double)LAY_SETUP_TOTAL.get() / var14 / 1000000.0,
            (double)LAY_SEC_TOTAL.get() / var14 / 1000000.0,
            (double)LAY_HMAP_TOTAL.get() / var14 / 1000000.0,
            (double)LAY_VER_TOTAL.get() / var14 / 1000000.0,
            (double)LAY_PATH_NS[1].get() / var14 / 1000000.0,
            (double)LAY_PATH_NS[2].get() / var14 / 1000000.0,
            (double)LAY_PATH_NS[3].get() / var14 / 1000000.0,
            (double)LAY_PATH_NS[4].get() / var14 / 1000000.0,
            (double)LAY_PATH_COUNT[1].get() / var14,
            (double)LAY_PATH_COUNT[2].get() / var14,
            (double)LAY_PATH_COUNT[3].get() / var14,
            (double)LAY_PATH_COUNT[4].get() / var14,
            BULK_FILLED.get(),
            BULK_MIXED.get(),
            BULK_AIR.get(),
            BULK_BROKEN_COUNT.get(),
            CrusstyChunkGenerator.bulkFailReason == null ? "ok" : CrusstyChunkGenerator.bulkFailReason,
            CrusstyChunkGenerator.swapFail,
            MARKS_SEEN.get(),
            MARKS_LANDED.get(),
            BRIDGE_NO_CHUNK.get(),
            BRIDGE_ERROR.get(),
            BEARD_CHUNKS.get(),
            BEARD_PIECES.get()
         );
         return var16
            + String.format(
               " [biome_fill=%.2fms n=%d cpu=%.2fms]",
               (double)BIOME_TOTAL.get() / Math.max(1L, BIOME_N.get()) / 1000000.0,
               BIOME_N.get(),
               (double)BIOME_CPU.get() / Math.max(1L, BIOME_N.get()) / 1000000.0
            );
      }
   }

   static long count() {
      return COUNT.get();
   }
}
