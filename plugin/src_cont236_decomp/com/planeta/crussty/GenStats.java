/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.Material
 */
package com.planeta.crussty;

import com.planeta.crussty.CrusstyChunkGenerator;
import com.planeta.crussty.DecoStats;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Material;

public final class GenStats {
    static final Material[] MATERIALS = new Material[]{Material.AIR, Material.STONE, Material.BEDROCK, Material.WATER, Material.GRASS_BLOCK, Material.DIRT, Material.DEEPSLATE, Material.SAND, Material.GRAVEL, Material.GRANITE, Material.DIORITE, Material.ANDESITE, Material.TUFF, Material.SANDSTONE, Material.CLAY, Material.POWDER_SNOW, Material.ICE, Material.LAVA, Material.COPPER_ORE, Material.RAW_COPPER_BLOCK, Material.DEEPSLATE_IRON_ORE, Material.RAW_IRON_BLOCK};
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
    static final AtomicLong BULK_FILLED;
    static final AtomicLong BULK_MIXED;
    static final AtomicLong BULK_AIR;
    static final AtomicLong BULK_BROKEN_COUNT;
    static final AtomicLong MARKS_SEEN;
    static final AtomicLong MARKS_LANDED;
    static final AtomicLong LAY_SETUP_TOTAL;
    static final AtomicLong LAY_SEC_TOTAL;
    static final AtomicLong LAY_HMAP_TOTAL;
    static final AtomicLong LAY_VER_TOTAL;
    static final AtomicLong[] LAY_PATH_NS;
    static final AtomicLong[] LAY_PATH_COUNT;
    static final AtomicLong BRIDGE_NO_CHUNK;
    static final AtomicLong BRIDGE_ERROR;
    static final AtomicLong BEARD_PIECES;
    static final AtomicLong BEARD_CHUNKS;
    private static volatile int WIN_MIN_X;
    private static volatile int WIN_MIN_Z;
    private static volatile int WIN_N;
    private static final AtomicLong WIN_INSIDE;
    private static final AtomicLong WIN_TOTAL;
    private static final AtomicLong WIN_OUTSIDE;
    private static final AtomicLong WIN_OUTSIDE_NANOS;
    private static final AtomicLong WIN_NATIVE;
    private static final AtomicLong WIN_LAYOUT;
    private static final AtomicLong WIN_BEARD;
    private static final AtomicLong WIN_MARKS;
    private static final AtomicLong WIN_CARVER;
    private static volatile long WIN_T_FIRST;
    private static volatile long WIN_T_LAST;
    private static final AtomicLong WIN_DECO_INSIDE;
    private static volatile long WIN_DECO_FIRST;
    private static volatile long WIN_DECO_LAST;
    private static volatile long WIN_T_ARMED;
    private static final int WRING = 8192;
    private static final long[] W_START;
    private static final long[] W_WALL;
    private static final AtomicLong W_N;

    static long threadCpuNano() {
        ThreadMXBean threadMXBean = THREAD_MX;
        if (threadMXBean == null) {
            THREAD_MX = threadMXBean = ManagementFactory.getThreadMXBean();
        }
        return threadMXBean.isCurrentThreadCpuTimeSupported() ? threadMXBean.getCurrentThreadCpuTime() : 0L;
    }

    private GenStats() {
    }

    public static String winHistLine() {
        long l = WIN_T_ARMED;
        long l2 = W_N.get();
        if (l != 0L && l2 >= 2L) {
            int n;
            int n2 = (int)Math.min(l2, 8192L);
            long[] lArray = new long[n2];
            System.arraycopy(W_START, 0, lArray, 0, n2);
            Arrays.sort(lArray);
            double d = (double)(lArray[0] - l) / 1000000.0;
            double d2 = (double)(lArray[n2 - 1] - lArray[0]) / 1000000.0;
            double[] dArray = new double[]{0.1, 0.25, 0.5, 0.75, 0.95, 1.0};
            StringBuilder stringBuilder = new StringBuilder("winhist: ramp=").append(String.format("%.0f", d)).append("ms span=").append(String.format("%.0f", d2)).append("ms at");
            for (double d3 : dArray) {
                n = (int)Math.min((long)(n2 - 1), Math.round(d3 * (double)(n2 - 1)));
                stringBuilder.append(' ').append(String.format("%.0f", (double)(lArray[n] - lArray[0]) / 1000000.0));
            }
            int n3 = 0;
            int n4 = 0;
            int n5 = 0;
            int n6 = 0;
            int n7 = 0;
            n = 0;
            double d4 = 0.0;
            for (int i = 1; i < n2; ++i) {
                double d5 = (double)(lArray[i] - lArray[i - 1]) / 1000000.0;
                if (d5 > d4) {
                    d4 = d5;
                }
                if (d5 <= 5.0) {
                    ++n3;
                    continue;
                }
                if (d5 <= 15.0) {
                    ++n4;
                    continue;
                }
                if (d5 <= 30.0) {
                    ++n5;
                    continue;
                }
                if (d5 <= 60.0) {
                    ++n6;
                    continue;
                }
                if (d5 <= 120.0) {
                    ++n7;
                    continue;
                }
                ++n;
            }
            stringBuilder.append(" maxGap=").append(String.format("%.0f", d4)).append(" gaps[<=5=").append(n3).append(" 5-15=").append(n4).append(" 15-30=").append(n5).append(" 30-60=").append(n6).append(" 60-120=").append(n7).append(" >120=").append(n).append(']');
            return stringBuilder.toString();
        }
        return "winhist: no window data (armed=" + (l != 0L) + " n=" + l2 + ")";
    }

    static int[] windowRect() {
        int[] nArray;
        int n = WIN_N;
        if (n == 0) {
            nArray = null;
        } else {
            int[] nArray2 = new int[3];
            nArray2[0] = WIN_MIN_X;
            nArray2[1] = WIN_MIN_Z;
            nArray = nArray2;
            nArray2[2] = n;
        }
        return nArray;
    }

    static void window(int n, int n2, int n3) {
        WIN_MIN_X = n;
        WIN_MIN_Z = n2;
        WIN_N = n3;
        DecoStats.diagLine("arm rect[" + n + "," + n2 + "," + n3 + "]");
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

    static void noteDeco(int n, int n2) {
        if (WIN_N != 0 && n >= WIN_MIN_X && n <= WIN_MIN_X + WIN_N && n2 >= WIN_MIN_Z && n2 <= WIN_MIN_Z + WIN_N) {
            long l = System.nanoTime();
            if (WIN_DECO_FIRST == 0L) {
                WIN_DECO_FIRST = l;
            }
            WIN_DECO_LAST = l;
            WIN_DECO_INSIDE.incrementAndGet();
        }
    }

    static long winDecoInside() {
        return WIN_DECO_INSIDE.get();
    }

    static String windowSnapshot() {
        if (WIN_N == 0) {
            return "window: never armed";
        }
        long l = WIN_INSIDE.get();
        if (l == 0L) {
            return String.format("window[%d..%d,%d..%d] inside=0", WIN_MIN_X, WIN_MIN_X + WIN_N, WIN_MIN_Z, WIN_MIN_Z + WIN_N);
        }
        double d = (double)(WIN_T_LAST - WIN_T_FIRST) / 1000000.0;
        double d2 = WIN_T_FIRST > 0L && WIN_T_ARMED > 0L ? (double)(WIN_T_FIRST - WIN_T_ARMED) / 1000000.0 : 0.0;
        double d3 = 0.0;
        long l2 = 0L;
        long l3 = Math.min(W_N.get(), 8192L);
        if (l3 > 0L) {
            long[][] lArray3 = new long[(int)l3 * 2][2];
            int n = 0;
            while ((long)n < l3) {
                lArray3[2 * n][0] = W_START[n];
                lArray3[2 * n][1] = 1L;
                lArray3[2 * n + 1][0] = W_START[n] + W_WALL[n];
                lArray3[2 * n + 1][1] = -1L;
                ++n;
            }
            Arrays.sort(lArray3, (lArray, lArray2) -> lArray[0] != lArray2[0] ? Long.compare(lArray[0], lArray2[0]) : Long.compare(lArray2[1], lArray[1]));
            long l4 = 0L;
            long l5 = 0L;
            long l6 = 0L;
            for (long[] lArray4 : lArray3) {
                if (l4 == 1L && lArray4[1] == -1L) {
                    d3 += (double)(lArray4[0] - l5) / 1000000.0;
                } else if (l4 == 0L && lArray4[1] == 1L) {
                    l5 = lArray4[0];
                }
                l6 = Math.max(l6, l4 += lArray4[1]);
            }
            l2 = l6;
        }
        double d4 = d > 0.0 ? 100.0 * d3 / d : 0.0;
        double d5 = l;
        double d6 = WIN_DECO_LAST > 0L && WIN_T_LAST > 0L ? (double)(WIN_DECO_LAST - WIN_T_LAST) / 1000000.0 : 0.0;
        double d7 = WIN_DECO_LAST > 0L && WIN_T_FIRST > 0L ? (double)(WIN_DECO_LAST - WIN_T_FIRST) / 1000000.0 / (double)l : 0.0;
        return String.format("window[%d..%d,%d..%d] inside=%d span=%.2fms ramp=%.0fms e2e=%.2fms/chunk gen=%.2f native=%.2f layout=%.2f beard=%.2f marks=%.2f carver=%.2f busy=%.1fms/chunk cover=%.1f%% maxconc=%d margin_fills=%d margin_fill_cpu=%.1fms/ch fill_skip=%d deco_inside=%d deco_tail=%.0fms e2e_deco=%.2f direct[hit=%d live=%d served=%d cache=%d]", WIN_MIN_X, WIN_MIN_X + WIN_N, WIN_MIN_Z, WIN_MIN_Z + WIN_N, l, d, d2, d / (double)l, (double)WIN_TOTAL.get() / d5 / 1000000.0, (double)WIN_NATIVE.get() / d5 / 1000000.0, (double)WIN_LAYOUT.get() / d5 / 1000000.0, (double)WIN_BEARD.get() / d5 / 1000000.0, (double)WIN_MARKS.get() / d5 / 1000000.0, (double)WIN_CARVER.get() / d5 / 1000000.0, l3 > 0L ? d3 / (double)l3 : 0.0, d4, l2, WIN_OUTSIDE.get(), (double)(WIN_OUTSIDE_NANOS.get() / l) / 1000000.0, CrusstyChunkGenerator.fillMarginSkipped(), WIN_DECO_INSIDE.get(), d6, d7, CrusstyChunkGenerator.DIRECT_HITS.get(), CrusstyChunkGenerator.DIRECT_LIVE.get(), CrusstyChunkGenerator.directServedSize(), CrusstyChunkGenerator.directCacheSize());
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
        for (AtomicLong atomicLong : LAY_PATH_NS) {
            atomicLong.set(0L);
        }
        for (AtomicLong atomicLong : LAY_PATH_COUNT) {
            atomicLong.set(0L);
        }
        BRIDGE_NO_CHUNK.set(0L);
        BRIDGE_ERROR.set(0L);
        BEARD_CHUNKS.set(0L);
        BEARD_PIECES.set(0L);
        Arrays.fill(NANOS, 0L);
        Arrays.fill(NATIVE_NANOS, 0L);
    }

    static void recordCarver(long l, int n, int n2) {
        if (WIN_N > 0 && n >= WIN_MIN_X && n <= WIN_MIN_X + WIN_N && n2 >= WIN_MIN_Z && n2 <= WIN_MIN_Z + WIN_N) {
            WIN_CARVER.addAndGet(l);
        }
    }

    static void record(long l, long l2, long l3, long l4, long l5, int n, int n2) {
        long l6 = COUNT.getAndIncrement();
        GenStats.NANOS[(int)(l6 % 4096L)] = l;
        GenStats.NATIVE_NANOS[(int)(l6 % 4096L)] = l2;
        TOTAL.addAndGet(l);
        NATIVE_TOTAL.addAndGet(l2);
        LAYOUT_TOTAL.addAndGet(l3);
        BEARD_TOTAL.addAndGet(l4);
        MARKS_TOTAL.addAndGet(l5);
        if (WIN_N > 0 && n >= WIN_MIN_X && n <= WIN_MIN_X + WIN_N && n2 >= WIN_MIN_Z && n2 <= WIN_MIN_Z + WIN_N) {
            long l7 = System.nanoTime();
            if (WIN_T_FIRST == 0L) {
                WIN_T_FIRST = l7 - l;
            }
            WIN_T_LAST = l7;
            WIN_INSIDE.incrementAndGet();
            WIN_TOTAL.addAndGet(l);
            WIN_NATIVE.addAndGet(l2);
            WIN_LAYOUT.addAndGet(l3);
            WIN_BEARD.addAndGet(l4);
            WIN_MARKS.addAndGet(l5);
            long l8 = W_N.getAndIncrement();
            if (l8 < 8192L) {
                GenStats.W_START[(int)l8] = l7 - l;
                GenStats.W_WALL[(int)l8] = l;
            }
        } else if (WIN_N > 0) {
            WIN_OUTSIDE.incrementAndGet();
            WIN_OUTSIDE_NANOS.addAndGet(l);
        }
    }

    static String snapshot() {
        long l = Math.min(COUNT.get(), 4096L);
        if (l == 0L) {
            return "no chunks generated yet";
        }
        long[] lArray = new long[(int)l];
        System.arraycopy(NANOS, 0, lArray, 0, (int)l);
        Arrays.sort(lArray);
        long l2 = lArray[(int)(l / 2L)];
        long l3 = lArray[(int)Math.min(l - 1L, (long)((double)l * 0.99))];
        long l4 = lArray[0];
        long[] lArray2 = new long[(int)l];
        System.arraycopy(NATIVE_NANOS, 0, lArray2, 0, (int)l);
        Arrays.sort(lArray2);
        long l5 = lArray2[(int)l / 2];
        double d = (double)(TOTAL.get() / Math.max(1L, COUNT.get())) / 1000.0;
        long l6 = Math.max(1L, COUNT.get());
        String string = String.format("chunks=%d  mean=%.1fus  min=%.1fus  p50=%.1fus  p99=%.1fus  max=%.1fus  [native=%.2fms nat_p50=%.2fms layout=%.2fms beard=%.2fms marks=%.2fms]  [lay setup=%.2f sec=%.2f hmap=%.2f verify=%.2f | uni=%.2f/%.1f lin=%.2f/%.1f glob=%.2f/%.1f pb=%.2f/%.2f]  [sections filled=%d mixed=%d air=%d v1fallback=%d bulk=%s]  swapfail=%s  marks_seen=%d marks_landed=%d bridge_no_chunk=%d bridge_err=%d beard_chunks=%d beard_pieces=%d", COUNT.get(), d, (double)l4 / 1000.0, (double)l2 / 1000.0, (double)l3 / 1000.0, (double)lArray[(int)(l - 1L)] / 1000.0, (double)NATIVE_TOTAL.get() / (double)l6 / 1000000.0, (double)l5 / 1000000.0, (double)LAYOUT_TOTAL.get() / (double)l6 / 1000000.0, (double)BEARD_TOTAL.get() / (double)l6 / 1000000.0, (double)MARKS_TOTAL.get() / (double)l6 / 1000000.0, (double)LAY_SETUP_TOTAL.get() / (double)l6 / 1000000.0, (double)LAY_SEC_TOTAL.get() / (double)l6 / 1000000.0, (double)LAY_HMAP_TOTAL.get() / (double)l6 / 1000000.0, (double)LAY_VER_TOTAL.get() / (double)l6 / 1000000.0, (double)LAY_PATH_NS[1].get() / (double)l6 / 1000000.0, (double)LAY_PATH_NS[2].get() / (double)l6 / 1000000.0, (double)LAY_PATH_NS[3].get() / (double)l6 / 1000000.0, (double)LAY_PATH_NS[4].get() / (double)l6 / 1000000.0, (double)LAY_PATH_COUNT[1].get() / (double)l6, (double)LAY_PATH_COUNT[2].get() / (double)l6, (double)LAY_PATH_COUNT[3].get() / (double)l6, (double)LAY_PATH_COUNT[4].get() / (double)l6, BULK_FILLED.get(), BULK_MIXED.get(), BULK_AIR.get(), BULK_BROKEN_COUNT.get(), CrusstyChunkGenerator.bulkFailReason == null ? "ok" : CrusstyChunkGenerator.bulkFailReason, CrusstyChunkGenerator.swapFail, MARKS_SEEN.get(), MARKS_LANDED.get(), BRIDGE_NO_CHUNK.get(), BRIDGE_ERROR.get(), BEARD_CHUNKS.get(), BEARD_PIECES.get());
        return string + String.format(" [biome_fill=%.2fms n=%d cpu=%.2fms]", (double)BIOME_TOTAL.get() / (double)Math.max(1L, BIOME_N.get()) / 1000000.0, BIOME_N.get(), (double)BIOME_CPU.get() / (double)Math.max(1L, BIOME_N.get()) / 1000000.0);
    }

    static long count() {
        return COUNT.get();
    }

    static {
        BULK_FILLED = new AtomicLong();
        BULK_MIXED = new AtomicLong();
        BULK_AIR = new AtomicLong();
        BULK_BROKEN_COUNT = new AtomicLong();
        MARKS_SEEN = new AtomicLong();
        MARKS_LANDED = new AtomicLong();
        LAY_SETUP_TOTAL = new AtomicLong();
        LAY_SEC_TOTAL = new AtomicLong();
        LAY_HMAP_TOTAL = new AtomicLong();
        LAY_VER_TOTAL = new AtomicLong();
        LAY_PATH_NS = new AtomicLong[]{new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong()};
        LAY_PATH_COUNT = new AtomicLong[]{new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong()};
        BRIDGE_NO_CHUNK = new AtomicLong();
        BRIDGE_ERROR = new AtomicLong();
        BEARD_PIECES = new AtomicLong();
        BEARD_CHUNKS = new AtomicLong();
        WIN_INSIDE = new AtomicLong();
        WIN_TOTAL = new AtomicLong();
        WIN_OUTSIDE = new AtomicLong();
        WIN_OUTSIDE_NANOS = new AtomicLong();
        WIN_NATIVE = new AtomicLong();
        WIN_LAYOUT = new AtomicLong();
        WIN_BEARD = new AtomicLong();
        WIN_MARKS = new AtomicLong();
        WIN_CARVER = new AtomicLong();
        WIN_DECO_INSIDE = new AtomicLong();
        W_START = new long[8192];
        W_WALL = new long[8192];
        W_N = new AtomicLong();
    }
}

