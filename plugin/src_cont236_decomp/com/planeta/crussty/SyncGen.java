/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.server.level.ServerChunkCache
 *  net.minecraft.server.level.TicketType
 *  net.minecraft.world.level.ChunkPos
 *  net.minecraft.world.level.chunk.status.ChunkStatus
 *  org.bukkit.Bukkit
 *  org.bukkit.World
 */
package com.planeta.crussty;

import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.CoverStage;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.Bukkit;
import org.bukkit.World;

public final class SyncGen {
    private static final Logger LOG = Logger.getLogger("CrusstyGen");
    static final AtomicLong WARM_DONE = new AtomicLong();
    static volatile long CUR_START = 0L;
    static volatile String CUR_POS = "";
    static volatile boolean WATCH_ON = false;

    private SyncGen() {
    }

    public static String gen(World world, int n, int n2, int n3) throws Exception {
        return SyncGen.fire(world, n, n2, n3, false);
    }

    public static String warm(World world, int n, int n2, int n3) throws Exception {
        return SyncGen.fire(world, n, n2, n3, true);
    }

    public static String waves(World world, int n, int n2, int n3) throws Exception {
        return SyncGen.fireWaves(world, n, n2, n3);
    }

    public static String waves2(World world, int n, int n2, int n3) throws Exception {
        Thread thread = new Thread(() -> {
            try {
                SyncGen.driveWaves2(world, n, n2, n3);
            }
            catch (Throwable throwable) {
                LOG.warning("[waves2] failed: " + String.valueOf(throwable));
            }
        }, "crus-waves2");
        thread.setDaemon(true);
        thread.start();
        return "started waves2 rect[" + n + ".." + (n + n3) + "," + n2 + ".." + (n2 + n3) + "] \u2014 result in server log [waves2]";
    }

    private static long wavesPollMs(long l) {
        try {
            return Long.parseLong(System.getenv("CRUS_WAVES_POLL_MS").trim());
        }
        catch (Throwable throwable) {
            return l;
        }
    }

    private static void runOnMain(Runnable runnable) throws Exception {
        CountDownLatch countDownLatch = new CountDownLatch(1);
        Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("CrusstyGen"), () -> {
            try {
                runnable.run();
            }
            finally {
                countDownLatch.countDown();
            }
        });
        countDownLatch.await(30L, TimeUnit.SECONDS);
    }

    private static void driveWaves2(World world, int n, int n2, int n3) throws Exception {
        Object object = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
        ServerChunkCache serverChunkCache = (ServerChunkCache)object.getClass().getMethod("getChunkSource", new Class[0]).invoke(object, new Object[0]);
        Method method = serverChunkCache.getClass().getMethod("addTicketAtLevel", TicketType.class, ChunkPos.class, Integer.TYPE);
        Method method2 = serverChunkCache.getClass().getMethod("removeTicketAtLevel", TicketType.class, ChunkPos.class, Integer.TYPE);
        Class<?> clazz = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
        Method method3 = clazz.getMethod("getTicketLevel", ChunkStatus.class);
        Object object2 = null;
        for (Method method4 : object.getClass().getMethods()) {
            if (!method4.getName().equals("moonrise$getChunkTaskScheduler") || method4.getParameterCount() != 0) continue;
            method4.setAccessible(true);
            object2 = method4.invoke(object, new Object[0]);
            break;
        }
        if (object2 == null) {
            LOG.warning("[waves2] scheduler resolve failed");
        } else {
            int n4;
            int n5;
            Method method4;
            Object object3 = object2.getClass().getField("chunkHolderManager").get(object2);
            Method method5 = object3.getClass().getMethod("getChunkHolder", Integer.TYPE, Integer.TYPE);
            Class<?> clazz2 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder");
            method4 = clazz2.getMethod("getChunkIfPresent", ChunkStatus.class);
            int n6 = (Integer)method3.invoke(null, ChunkStatus.TERRAIN);
            int n7 = (Integer)method3.invoke(null, ChunkStatus.FEATURES);
            int n8 = (Integer)method3.invoke(null, ChunkStatus.LIGHT);
            byte by = 1;
            Method method6 = serverChunkCache.getClass().getMethod("getChunk", Integer.TYPE, Integer.TYPE, ChunkStatus.class, Boolean.TYPE);
            boolean bl = !"0".equals(System.getenv("CRUS_WAVES_BURST"));
            String string = System.getenv("CRUS_WAVES_RAMP");
            boolean bl2 = "2".equals(string);
            if (!bl && WARM_DONE.get() == 0L) {
                SyncGen.runOnMain(() -> {
                    try {
                        long l = SyncGen.warmupDeps(serverChunkCache, method6, n, n2, n3);
                        LOG.info("[waves2] dep warmup (rect+ring8 SS/BIOMES + od8 TERRAIN): " + l + "ms (setup, not measured)");
                    }
                    catch (Throwable throwable) {
                        LOG.warning("[waves2] dep warmup failed: " + String.valueOf(throwable));
                    }
                });
            }
            long l = System.nanoTime();
            boolean bl3 = "1".equals(System.getenv("CRUS_PHASE_CPU"));
            ThreadMXBean threadMXBean = bl3 ? ManagementFactory.getThreadMXBean() : null;
            HashMap<Long, Object> hashMap = new HashMap<Long, Object>();
            HashMap<Long, Long> hashMap2 = new HashMap<Long, Long>();
            ArrayList arrayList = new ArrayList();
            for (int i = 0; i < 3; ++i) {
                arrayList.add(new HashMap());
            }
            long l2 = bl3 ? System.nanoTime() : 0L;
            boolean bl4 = "1".equals(System.getenv("CRUS_WAVE_MARK"));
            long[] lArray = new long[4];
            String[] stringArray = new String[]{"TERRAIN", "FEATURES", "LIGHT", "FULL"};
            ChunkStatus[] chunkStatusArray = new ChunkStatus[]{ChunkStatus.TERRAIN, ChunkStatus.FEATURES, ChunkStatus.LIGHT, ChunkStatus.FULL};
            int[] nArray = new int[]{n6, n7, n8, 31};
            int[] nArray2 = new int[]{(n3 + 1) * (n3 + 1), (n3 + 1) * (n3 + 1), (n3 + 3) * (n3 + 3), (n3 + 1) * (n3 + 1)};
            if (bl) {
                LOG.info("[waves2] burst mode rect[" + n + ".." + (n + n3) + "]: all 4 ticket layers armed at once (pipelined, no wave barriers, no dep-warmup)");
                SyncGen.runOnMain(() -> {
                    try {
                        for (int n5 : nArray) {
                            for (int i = -by; i <= n3 + by; ++i) {
                                for (int j = -by; j <= n3 + by; ++j) {
                                    method.invoke((Object)serverChunkCache, TicketType.FORCED, new ChunkPos(n + j, n2 + i), n5);
                                }
                            }
                        }
                        if (bl2) {
                            CoverStage.processTickets(world);
                        }
                    }
                    catch (Exception exception) {
                        LOG.warning("[waves2] burst add failed: " + String.valueOf(exception));
                    }
                });
                try {
                    ChunkGenNative.decoProfMark();
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
                long l3 = System.nanoTime();
                int[] nArray3 = new int[4];
                boolean[] blArray = new boolean[4];
                var42_48 = System.currentTimeMillis() + 120000L;
                boolean bl5 = !"0".equals(System.getenv("CRUS_WAVES_PUMP"));
                n5 = "2".equals(System.getenv("CRUS_WAVES_PUMP"));
                var46_55 = "1".equals(System.getenv("CRUS_WAVES_P2PUMP")) ? 1 : 0;
                var47_59 = "3".equals(System.getenv("CRUS_WAVES_PUMP")) ? 1 : 0;
                long l4 = var47_59 != 0 ? SyncGen.wavesPollMs(3L) : 10L;
                boolean bl6 = false;
                World world2 = world;
                int n9 = n3 + 3;
                n4 = "1".equals(System.getenv("CRUS_TICKMAP"));
                int n10 = 0;
                int n11 = -1;
                int n12 = -1;
                int n13 = -1;
                int n14 = -1;
                Object[] objectArray = new Object[n9 * n9];
                boolean[] blArray2 = new boolean[n9 * n9];
                boolean[] blArray3 = new boolean[n9 * n9];
                boolean[] blArray4 = new boolean[n9 * n9];
                boolean[] blArray5 = new boolean[n9 * n9];
                int[] nArray4 = new int[4];
                Runnable runnable = () -> SyncGen.lambda$driveWaves2$2(n5 != 0, n3, n9, blArray2, world2, n, n2, blArray3, blArray4, var46_55 != 0, blArray);
                if (bl2) {
                    try {
                        runnable.run();
                        CoverStage.processTickets(world);
                    }
                    catch (Throwable throwable) {
                        LOG.warning("[waves2] early ramp sweep failed once, canon cadence continues: " + String.valueOf(throwable));
                    }
                }
                while (System.currentTimeMillis() < var42_48) {
                    int n15;
                    int n16;
                    for (n16 = -1; n16 <= n3 + 1; ++n16) {
                        for (n15 = -1; n15 <= n3 + 1; ++n15) {
                            Object object4;
                            int n17;
                            block73: {
                                block72: {
                                    boolean bl7;
                                    block71: {
                                        n17 = (n16 + 1) * n9 + (n15 + 1);
                                        object4 = objectArray[n17];
                                        if (object4 == null) {
                                            try {
                                                object4 = method5.invoke(object3, n + n15, n2 + n16);
                                            }
                                            catch (Throwable throwable) {
                                                continue;
                                            }
                                            if (object4 == null) continue;
                                            objectArray[n17] = object4;
                                        }
                                        if (!blArray4[n17]) {
                                            try {
                                                if (method4.invoke(object4, chunkStatusArray[2]) == null) break block71;
                                                blArray4[n17] = true;
                                                nArray4[2] = nArray4[2] + 1;
                                            }
                                            catch (Throwable throwable) {
                                                objectArray[n17] = null;
                                                continue;
                                            }
                                        }
                                    }
                                    boolean bl8 = bl7 = n16 >= 0 && n16 <= n3 && n15 >= 0 && n15 <= n3;
                                    if (!bl7) continue;
                                    if (!blArray2[n17]) {
                                        try {
                                            if (method4.invoke(object4, chunkStatusArray[0]) == null) break block72;
                                            blArray2[n17] = true;
                                            nArray4[0] = nArray4[0] + 1;
                                        }
                                        catch (Throwable throwable) {
                                            objectArray[n17] = null;
                                            continue;
                                        }
                                    }
                                }
                                if (!blArray3[n17]) {
                                    try {
                                        if (method4.invoke(object4, chunkStatusArray[1]) == null) break block73;
                                        blArray3[n17] = true;
                                        nArray4[1] = nArray4[1] + 1;
                                    }
                                    catch (Throwable throwable) {
                                        objectArray[n17] = null;
                                        continue;
                                    }
                                }
                            }
                            if (blArray5[n17]) continue;
                            try {
                                if (method4.invoke(object4, chunkStatusArray[3]) == null) continue;
                                blArray5[n17] = true;
                                nArray4[3] = nArray4[3] + 1;
                                continue;
                            }
                            catch (Throwable throwable) {
                                objectArray[n17] = null;
                            }
                        }
                    }
                    nArray3[0] = nArray4[0];
                    nArray3[1] = nArray4[1];
                    nArray3[2] = nArray4[2];
                    nArray3[3] = nArray4[3];
                    if (n4 != 0) {
                        n16 = 0;
                        for (n15 = 0; n15 < objectArray.length; ++n15) {
                            if (objectArray[n15] == null) continue;
                            ++n16;
                        }
                        n10 = n16;
                        if (nArray4[0] != n11 || nArray4[1] != n12 || nArray4[2] != n13 || nArray4[3] != n14) {
                            n11 = nArray4[0];
                            n12 = nArray4[1];
                            n13 = nArray4[2];
                            n14 = nArray4[3];
                            LOG.info("[tickmap] wall=" + (System.nanoTime() - l3) / 1000000L + "ms h=" + n10 + " terr=" + n11 + " feat=" + n12 + " light=" + n13 + " full=" + n14);
                        }
                    }
                    long l5 = System.nanoTime();
                    for (int i = 0; i < 4; ++i) {
                        if (blArray[i] || nArray3[i] < nArray2[i]) continue;
                        blArray[i] = true;
                        lArray[i] = (l5 - l3) / 1000000L;
                        if (!bl4) continue;
                        LOG.info("[waves2] wave " + stringArray[i] + " complete wall=" + lArray[i] + "ms rect[" + n + ".." + (n + n3) + "]");
                    }
                    if (bl3) {
                        long[] lArray2;
                        long l6 = System.nanoTime();
                        int n18 = !blArray[0] ? 0 : (!blArray[1] ? 1 : 2);
                        l2 = l6;
                        HashMap hashMap3 = (HashMap)arrayList.get(n18);
                        for (long l7 : lArray2 = threadMXBean.getAllThreadIds()) {
                            long l8 = threadMXBean.getThreadCpuTime(l7);
                            if (l8 < 0L) continue;
                            Long l9 = hashMap2.put(l7, l8);
                            if (l9 != null && l8 > l9) {
                                hashMap3.merge(l7, l8 - l9, Long::sum);
                            }
                            if (hashMap.containsKey(l7)) continue;
                            try {
                                ThreadInfo threadInfo = threadMXBean.getThreadInfo(l7);
                                if (threadInfo == null) continue;
                                hashMap.put(l7, threadInfo.getThreadName());
                            }
                            catch (Throwable throwable) {
                                hashMap.put(l7, "?" + l7);
                            }
                        }
                    }
                    if (blArray[3]) break;
                    if (!(!bl5 || bl6 || blArray[0] && blArray[1] && blArray[2])) {
                        if (var47_59 != 0) {
                            try {
                                runnable.run();
                            }
                            catch (Throwable throwable) {
                                bl6 = true;
                                LOG.warning("[waves2] pump lane failed once (off-main), disabled: " + String.valueOf(throwable));
                            }
                        } else if (var46_55 != 0 && blArray[1] && !blArray[3]) {
                            try {
                                runnable.run();
                                CoverStage.processTickets(world2);
                            }
                            catch (Throwable throwable) {
                                bl6 = true;
                                LOG.warning("[waves2] pump lane failed once (p2 off-main), disabled: " + String.valueOf(throwable));
                            }
                        } else {
                            try {
                                SyncGen.runOnMain(runnable);
                            }
                            catch (Throwable throwable) {
                                bl6 = true;
                                LOG.warning("[waves2] pump lane failed once, disabled: " + String.valueOf(throwable));
                            }
                        }
                    }
                    Thread.sleep(l4);
                }
                if (!blArray[3]) {
                    LOG.warning("[waves2] burst TIMEOUT full=" + nArray3[3] + "/" + nArray2[3] + " per-status=" + Arrays.toString(nArray3) + " targets=" + Arrays.toString(nArray2));
                    return;
                }
            } else {
                for (int i = 0; i < 4; ++i) {
                    int n19;
                    int n20 = nArray[i];
                    SyncGen.runOnMain(() -> {
                        try {
                            for (int i = -by; i <= n3 + by; ++i) {
                                for (int j = -by; j <= n3 + by; ++j) {
                                    method.invoke((Object)serverChunkCache, TicketType.FORCED, new ChunkPos(n + j, n2 + i), n20);
                                }
                            }
                        }
                        catch (Exception exception) {
                            LOG.warning("[waves2] add failed: " + String.valueOf(exception));
                        }
                    });
                    long l10 = System.nanoTime();
                    var42_48 = System.currentTimeMillis() + 120000L;
                    int[] nArray5 = new int[]{0};
                    while (System.currentTimeMillis() < var42_48) {
                        n5 = 0;
                        var46_55 = i == 2 ? -1 : 0;
                        var47_59 = n3 + (i == 2 ? 1 : 0);
                        for (n19 = var46_55; n19 <= var47_59; ++n19) {
                            for (int j = var46_55; j <= var47_59; ++j) {
                                Object object5 = method5.invoke(object3, n + j, n2 + n19);
                                if (object5 == null || method4.invoke(object5, chunkStatusArray[i]) == null) continue;
                                ++n5;
                            }
                        }
                        nArray5[0] = n5;
                        if (n5 >= nArray2[i]) break;
                        Thread.sleep(10L);
                    }
                    lArray[i] = (System.nanoTime() - l10) / 1000000L;
                    if (nArray5[0] >= nArray2[i]) continue;
                    StringBuilder stringBuilder = new StringBuilder();
                    try {
                        List list = (List)object3.getClass().getMethod("getChunkHolders", new Class[0]).invoke(object3, new Object[0]);
                        var47_59 = 0;
                        n19 = 0;
                        for (Object object5 : list) {
                            ++var47_59;
                            Field field = null;
                            Field field2 = null;
                            for (String string2 : new String[]{"chunkX", "x"}) {
                                try {
                                    field = object5.getClass().getDeclaredField(string2);
                                    break;
                                }
                                catch (Throwable throwable) {
                                }
                            }
                            for (String string2 : new String[]{"chunkZ", "z"}) {
                                try {
                                    field2 = object5.getClass().getDeclaredField(string2);
                                    break;
                                }
                                catch (Throwable throwable) {
                                }
                            }
                            if (field == null || field2 == null) continue;
                            field.setAccessible(true);
                            field2.setAccessible(true);
                            int n21 = field.getInt(object5);
                            int n22 = field2.getInt(object5);
                            if (n21 < n || n21 > n + n3 || n22 < n2 || n22 > n2 + n3) continue;
                            ++n19;
                            if (stringBuilder.length() >= 400) continue;
                            Object object6 = "?";
                            try {
                                object6 = clazz2.getMethod("getCurrentGenStatus", new Class[0]).invoke(object5, new Object[0]);
                            }
                            catch (Throwable throwable) {
                                // empty catch block
                            }
                            stringBuilder.append(String.format("(%d,%d gen=%s) ", n21, n22, object6));
                        }
                        LOG.warning("[waves2] wave " + stringArray[i] + " TIMEOUT ready=" + nArray5[0] + "/" + nArray2[i] + " holders=" + var47_59 + " inRect=" + n19 + " sample: " + String.valueOf(stringBuilder));
                    }
                    catch (Throwable throwable) {
                        LOG.warning("[waves2] wave " + stringArray[i] + " TIMEOUT ready=" + nArray5[0] + "/" + nArray2[i] + " (diag failed: " + String.valueOf(throwable) + ")");
                    }
                    return;
                }
            }
            int[] nArray6 = (int[])nArray.clone();
            SyncGen.runOnMain(() -> {
                try {
                    for (int n5 : nArray6) {
                        for (int i = -by; i <= n3 + by; ++i) {
                            for (int j = -by; j <= n3 + by; ++j) {
                                method2.invoke((Object)serverChunkCache, TicketType.FORCED, new ChunkPos(n + j, n2 + i), n5);
                            }
                        }
                    }
                }
                catch (Exception exception) {
                    LOG.warning("[waves2] remove failed: " + String.valueOf(exception));
                }
            });
            long l11 = (System.nanoTime() - l) / 1000000L;
            try {
                Class.forName("com.planeta.crussty.CoverStage").getMethod("releaseStaged", new Class[0]).invoke(null, new Object[0]);
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            int n23 = (n3 + 1) * (n3 + 1);
            double d = (double)l11 / (double)n23;
            LOG.info(String.format("[waves2] %s rect[%d..%d,%d..%d] wall=%dms per-chunk=%.2fms waves=[TERRAIN %dms | FEATURES %dms | LIGHT %dms | FULL %dms]", world.getName(), n, n + n3, n2, n2 + n3, l11, d, lArray[0], lArray[1], lArray[2], lArray[3]));
            if (bl3) {
                String[] stringArray2 = new String[]{"P0 arm->TERRAIN", "P1 TERRAIN->FEATURES", "P2 FEATURES->FULL"};
                for (n5 = 0; n5 < 3; ++n5) {
                    long l12 = n5 == 0 ? lArray[0] : (n5 == 1 ? lArray[1] - lArray[0] : lArray[3] - lArray[1]);
                    StringBuilder stringBuilder = new StringBuilder(String.format("[phase-cpu] %s wall=%dms", stringArray2[n5], l12));
                    HashMap hashMap4 = (HashMap)arrayList.get(n5);
                    ArrayList arrayList2 = new ArrayList(hashMap4.entrySet());
                    arrayList2.sort((entry, entry2) -> Long.compare((Long)entry2.getValue(), (Long)entry.getValue()));
                    long l13 = 0L;
                    Iterator iterator = hashMap4.values().iterator();
                    while (iterator.hasNext()) {
                        long l14 = (Long)iterator.next();
                        l13 += l14;
                    }
                    stringBuilder.append(String.format(" total=%.3f CPU-s top:", (double)l13 / 1.0E9));
                    for (n4 = 0; n4 < Math.min(arrayList2.size(), 14); ++n4) {
                        stringBuilder.append(String.format(" %s=%.3f", hashMap.getOrDefault(arrayList2.get(n4).getKey(), "?" + String.valueOf(arrayList2.get(n4).getKey())), (double)((Long)arrayList2.get(n4).getValue()).longValue() / 1.0E9));
                    }
                    LOG.info(stringBuilder.toString());
                }
            }
        }
    }

    private static String fireWaves(World world, int n, int n2, int n3) throws Exception {
        Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("CrusstyGen"), () -> {
            try {
                SyncGen.runWaves(world, n, n2, n3);
            }
            catch (Throwable throwable) {
                LOG.warning("[syncwaves] failed: " + String.valueOf(throwable));
            }
        });
        return "started waves rect[" + n + ".." + (n + n3) + "," + n2 + ".." + (n2 + n3) + "] on main thread \u2014 result in server log [syncwaves]";
    }

    private static String runWaves(World world, int n, int n2, int n3) throws Exception {
        Method method2;
        Object object2 = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
        Object object3 = null;
        for (Method method2 : object2.getClass().getMethods()) {
            if (!method2.getName().equals("moonrise$getChunkTaskScheduler") || method2.getParameterCount() != 0) continue;
            method2.setAccessible(true);
            object3 = method2.invoke(object2, new Object[0]);
            break;
        }
        if (object3 == null) {
            return "waves: scheduler resolve failed";
        }
        Class<?> clazz = object3.getClass();
        Class<?> clazz2 = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus");
        Class<?> clazz3 = Class.forName("ca.spottedleaf.concurrentutil.util.Priority");
        method2 = Enum.valueOf(clazz3, "HIGH");
        Method method3 = clazz.getMethod("scheduleChunkLoad", Integer.TYPE, Integer.TYPE, Boolean.TYPE, clazz2, Boolean.TYPE, clazz3, Consumer.class);
        Object object4 = clazz2.getField("FEATURES").get(null);
        Object object5 = clazz2.getField("LIGHT").get(null);
        Object object6 = clazz2.getField("FULL").get(null);
        AtomicLong atomicLong = new AtomicLong();
        Consumer<Object> consumer = object -> atomicLong.incrementAndGet();
        long l = System.nanoTime();
        long[] lArray = new long[3];
        String[] stringArray = new String[]{"FEATURES", "LIGHT", "FULL"};
        Object[] objectArray = new Object[]{object4, object5, object6};
        int[] nArray = new int[]{(n3 + 1) * (n3 + 1), (n3 + 3) * (n3 + 3), (n3 + 1) * (n3 + 1)};
        for (int i = 0; i < 3; ++i) {
            atomicLong.set(0L);
            long l2 = System.nanoTime();
            for (int j = i == 1 ? -1 : 0; j <= n3 + (i == 1 ? 1 : 0); ++j) {
                for (int k = i == 1 ? -1 : 0; k <= n3 + (i == 1 ? 1 : 0); ++k) {
                    method3.invoke(object3, n + k, n2 + j, Boolean.TRUE, objectArray[i], Boolean.FALSE, method2, consumer);
                }
            }
            long l3 = System.nanoTime() + 30000000000L;
            while (atomicLong.get() < (long)nArray[i] && System.nanoTime() < l3) {
                LockSupport.parkNanos(500000L);
            }
            lArray[i] = (System.nanoTime() - l2) / 1000000L;
        }
        long l4 = (System.nanoTime() - l) / 1000000L;
        int n4 = (n3 + 1) * (n3 + 1);
        double d = (double)l4 / (double)n4;
        LOG.info(String.format("[syncwaves] %s rect[%d..%d,%d..%d] wall=%dms per-chunk=%.2fms waves=[FEATURES %dms | LIGHT %dms | FULL %dms]", world.getName(), n, n + n3, n2, n2 + n3, l4, d, lArray[0], lArray[1], lArray[2]));
        return String.format("syncwaves wall=%dms per-chunk=%.2fms", l4, d);
    }

    private static String fire(World world, int n, int n2, int n3, boolean bl) throws Exception {
        Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("CrusstyGen"), () -> {
            try {
                SyncGen.run(world, n, n2, n3, bl);
            }
            catch (Throwable throwable) {
                LOG.warning("[syncgen] failed: " + String.valueOf(throwable));
            }
        });
        return "started rect[" + n + ".." + (n + n3) + "," + n2 + ".." + (n2 + n3) + "] on main thread \u2014 result in server log [syncgen]";
    }

    private static long warmupDeps(Object object, Method method, int n, int n2, int n3) throws Exception {
        int n4;
        int n5;
        long l = System.nanoTime();
        int n6 = 8;
        for (n5 = -n6; n5 <= n3 + n6; ++n5) {
            for (n4 = -n6; n4 <= n3 + n6; ++n4) {
                method.invoke(object, n + n4, n2 + n5, ChunkStatus.BIOMES, true);
            }
        }
        for (n5 = -8; n5 <= n3 + 8; ++n5) {
            for (n4 = -8; n4 <= n3 + 8; ++n4) {
                method.invoke(object, n + n4, n2 + n5, ChunkStatus.TERRAIN, true);
            }
        }
        for (n5 = -1; n5 <= n3 + 1; ++n5) {
            for (n4 = -1; n4 <= n3 + 1; ++n4) {
                method.invoke(object, n + n4, n2 + n5, ChunkStatus.INITIALIZE_LIGHT, true);
            }
        }
        return (System.nanoTime() - l) / 1000000L;
    }

    private static String run(World world, int n, int n2, int n3, boolean bl) throws Exception {
        int n4;
        int n5;
        int n6;
        long l;
        boolean bl2;
        GenericDeclaration genericDeclaration;
        GenericDeclaration genericDeclaration2;
        Object object = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
        ServerChunkCache serverChunkCache = (ServerChunkCache)object.getClass().getMethod("getChunkSource", new Class[0]).invoke(object, new Object[0]);
        Method method = serverChunkCache.getClass().getMethod("getChunk", Integer.TYPE, Integer.TYPE, ChunkStatus.class, Boolean.TYPE);
        if (WARM_DONE.get() == 0L) {
            try {
                genericDeclaration2 = Class.forName("com.planeta.crussty.CrusstyChunkGenerator");
                boolean bl3 = (Boolean)((Class)genericDeclaration2).getMethod("directWarmRect", String.class, Integer.TYPE, Integer.TYPE, Integer.TYPE, Long.TYPE).invoke(null, world.getName(), n, n2, n3, 8000L);
                LOG.info("[syncgen] direct warm: " + (bl3 ? "FULL" : "partial/miss"));
            }
            catch (Throwable throwable) {
                LOG.info("[syncgen] direct warm skipped: " + String.valueOf(throwable));
            }
        }
        genericDeclaration2 = serverChunkCache.getClass().getMethod("addTicketAtLevel", TicketType.class, ChunkPos.class, Integer.TYPE);
        Method method2 = serverChunkCache.getClass().getMethod("removeTicketAtLevel", TicketType.class, ChunkPos.class, Integer.TYPE);
        int n7 = 1;
        int n8 = 31;
        if (bl) {
            Class<?> clazz = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
            genericDeclaration = clazz.getMethod("getTicketLevel", ChunkStatus.class);
            n8 = (Integer)((Method)genericDeclaration).invoke(null, ChunkStatus.TERRAIN);
        }
        int n9 = 37;
        try {
            genericDeclaration = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
            Method method3 = ((Class)genericDeclaration).getMethod("getTicketLevel", ChunkStatus.class);
            n9 = (Integer)method3.invoke(null, ChunkStatus.TERRAIN);
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        int n10 = n9;
        boolean bl4 = bl2 = "1".equals(System.getenv("CRUS_SYNC_NOTICKETS")) || WARM_DONE.get() > 0L;
        if (WARM_DONE.get() > 0L) {
            LOG.info("[syncgen] dep warmup SKIPPED (crussyncwarm already ran)");
        } else {
            l = SyncGen.warmupDeps(serverChunkCache, method, n, n2, n3);
            LOG.info("[syncgen] dep warmup (rect+ring8 SS/BIOMES + TERRAIN incl. interior): " + l + "ms (setup, not measured)");
        }
        if (bl2) {
            LOG.info("[syncgen] ticket adds skipped (" + (WARM_DONE.get() > 0L ? "warm holds @TERRAIN active \u2014 interior already materialized inline" : "CRUS_SYNC_NOTICKETS=1") + ")");
        } else {
            int n11 = bl ? 8 : n7;
            for (int i = -n11; i <= n3 + n11; ++i) {
                for (n6 = -n11; n6 <= n3 + n11; ++n6) {
                    ((Method)genericDeclaration2).invoke(serverChunkCache, TicketType.FORCED, new ChunkPos(n + n6, n2 + i), bl ? n8 : n10);
                }
            }
        }
        if (bl) {
            try {
                Object object2 = null;
                for (Method method4 : object.getClass().getMethods()) {
                    if (!method4.getName().equals("moonrise$getChunkTaskScheduler") || method4.getParameterCount() != 0) continue;
                    object2 = method4.invoke(object, new Object[0]);
                    break;
                }
                if (object2 != null) {
                    Method method4;
                    Object object3 = object2.getClass().getField("chunkHolderManager").get(object2);
                    Method method5 = object3.getClass().getMethod("getChunkHolder", Integer.TYPE, Integer.TYPE);
                    Class<?> clazz = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder");
                    method4 = clazz.getMethod("getChunkIfPresent", ChunkStatus.class);
                    long l2 = System.nanoTime();
                    int n12 = -1;
                    for (int i = 0; i < 3000; ++i) {
                        n12 = 0;
                        for (int j = 0; j <= n3; ++j) {
                            for (int k = 0; k <= n3; ++k) {
                                Object object4 = method5.invoke(object3, n + k, n2 + j);
                                if (object4 == null || method4.invoke(object4, ChunkStatus.TERRAIN) == null) continue;
                                ++n12;
                            }
                        }
                        if (n12 >= (n3 + 1) * (n3 + 1)) break;
                        Thread.sleep(10L);
                    }
                    LOG.info("[syncgen] warm drain: " + n12 + "/" + (n3 + 1) * (n3 + 1) + " rect chunks at TERRAIN in " + (System.nanoTime() - l2) / 1000000L + "ms");
                }
            }
            catch (Throwable throwable) {
                LOG.info("[syncgen] warm drain probe failed: " + String.valueOf(throwable));
            }
            if (!"0".equals(System.getenv("CRUS_SYNC_WARMLIGHT"))) {
                try {
                    long l3 = System.nanoTime();
                    Class<?> clazz = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
                    Method method6 = clazz.getMethod("getTicketLevel", ChunkStatus.class);
                    int n13 = (Integer)method6.invoke(null, ChunkStatus.FEATURES);
                    int n14 = (Integer)method6.invoke(null, ChunkStatus.LIGHT);
                    Object object5 = null;
                    for (Method method7 : object.getClass().getMethods()) {
                        if (!method7.getName().equals("moonrise$getChunkTaskScheduler") || method7.getParameterCount() != 0) continue;
                        object5 = method7.invoke(object, new Object[0]);
                        break;
                    }
                    if (object5 != null) {
                        int n15;
                        int n16;
                        int n17;
                        Object object6 = object5.getClass().getField("chunkHolderManager").get(object5);
                        Method method8 = object6.getClass().getMethod("getChunkHolder", Integer.TYPE, Integer.TYPE);
                        Class<?> clazz2 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder");
                        Method method9 = clazz2.getMethod("getChunkIfPresent", ChunkStatus.class);
                        for (n17 = -1; n17 <= n3 + 1; ++n17) {
                            for (n16 = -1; n16 <= n3 + 1; ++n16) {
                                ((Method)genericDeclaration2).invoke(serverChunkCache, TicketType.FORCED, new ChunkPos(n + n16, n2 + n17), n13);
                            }
                        }
                        n17 = 0;
                        for (n16 = 0; n16 < 3000; ++n16) {
                            n17 = 0;
                            for (int i = 0; i <= n3; ++i) {
                                for (n15 = 0; n15 <= n3; ++n15) {
                                    Object object7 = method8.invoke(object6, n + n15, n2 + i);
                                    if (object7 == null || method9.invoke(object7, ChunkStatus.FEATURES) == null) continue;
                                    ++n17;
                                }
                            }
                            if (n17 >= (n3 + 1) * (n3 + 1)) break;
                            Thread.sleep(10L);
                        }
                        long l4 = System.nanoTime();
                        for (n15 = -1; n15 <= n3 + 1; ++n15) {
                            for (int i = -1; i <= n3 + 1; ++i) {
                                ((Method)genericDeclaration2).invoke(serverChunkCache, TicketType.FORCED, new ChunkPos(n + i, n2 + n15), n14);
                            }
                        }
                        n15 = 0;
                        block26: for (int i = -1; i <= n3 + 1; ++i) {
                            for (int j = -1; j <= n3 + 1; ++j) {
                                try {
                                    if (method.invoke((Object)serverChunkCache, n + j, n2 + i, ChunkStatus.LIGHT, true) == null) continue;
                                    ++n15;
                                    continue;
                                }
                                catch (Throwable throwable) {
                                    continue block26;
                                }
                            }
                        }
                        LOG.info(String.format("[syncgen] warm-light: features=%dms light=%dms (light served %d/%d \u2014 rect+ring1 held @LIGHT)", (l4 - l3) / 1000000L, (System.nanoTime() - l4) / 1000000L, n15, (n3 + 3) * (n3 + 3)));
                    }
                }
                catch (Throwable throwable) {
                    LOG.warning("[syncgen] warm-light failed: " + String.valueOf(throwable));
                }
            }
            WARM_DONE.set(1L);
            LOG.info("[syncgen] warm-only done (tickets held, deps warm) \u2014 timed pass skipped");
            return "warm-only done";
        }
        l = System.nanoTime();
        n6 = 0;
        long l5 = Long.MAX_VALUE;
        long l6 = 0L;
        long[] lArray = new long[(n3 + 1) * (n3 + 1)];
        int n18 = 0;
        boolean bl5 = "1".equals(System.getenv("CRUS_SYNC_WATCH"));
        Thread thread = null;
        if (bl5) {
            WATCH_ON = true;
            thread = new Thread(() -> {
                int n = 0;
                long l2 = 0L;
                while (WATCH_ON && n < 10) {
                    long l3 = System.nanoTime();
                    if (l3 - l2 > 120000000L) {
                        l2 = l3;
                        ++n;
                        StringBuilder stringBuilder = new StringBuilder("[syncwatch] t=" + (l3 - l) / 1000000L + "ms cur=(" + CUR_POS + ")\n");
                        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
                            String string = entry.getKey().getName();
                            if (!string.startsWith("Server thread") && !string.startsWith("Paper Common Wo") && !string.startsWith("Chunk load Task") && !string.startsWith("Worker-Main") && !string.startsWith("crussty") && !string.toLowerCase().contains("light")) continue;
                            StackTraceElement[] stackTraceElementArray = entry.getValue();
                            stringBuilder.append("  ").append(string).append(": ");
                            for (int i = 0; i < Math.min(9, stackTraceElementArray.length); ++i) {
                                stringBuilder.append(i == 0 ? "" : " <- ").append(stackTraceElementArray[i].getClassName()).append('.').append(stackTraceElementArray[i].getMethodName()).append(':').append(stackTraceElementArray[i].getLineNumber());
                            }
                            stringBuilder.append('\n');
                        }
                        LOG.warning(stringBuilder.toString());
                    }
                    try {
                        Thread.sleep(5L);
                    }
                    catch (InterruptedException interruptedException) {
                        return;
                    }
                }
            }, "crus-syncwatch");
            thread.setDaemon(true);
            thread.start();
        }
        long[] lArray2 = new long[5];
        String[] stringArray = new String[]{"tickets", "TERRAIN", "FEATURES", "LIGHT", "FULL"};
        for (int i = 0; i <= n3; ++i) {
            for (int j = 0; j <= n3; ++j) {
                long l7 = System.nanoTime();
                CUR_POS = n + j + "," + (n2 + i);
                CUR_START = l7;
                Object object8 = method.invoke((Object)serverChunkCache, n + j, n2 + i, ChunkStatus.TERRAIN, true);
                long l8 = System.nanoTime();
                CUR_START = 0L;
                if (l8 - l7 >= 30000000L) {
                    StringBuilder stringBuilder = new StringBuilder("[syncgen] slow TERRAIN (" + (n + j) + "," + (n2 + i) + ") " + (l8 - l7) / 1000000L + "ms:\n");
                    for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
                        String string = entry.getKey().getName();
                        if (!string.startsWith("Server thread") && !string.startsWith("Paper Common Wo") && !string.startsWith("Chunk load Task") && !string.startsWith("Worker-Main")) continue;
                        StackTraceElement[] stackTraceElementArray = entry.getValue();
                        stringBuilder.append("  ").append(string).append(": ");
                        for (n5 = 0; n5 < Math.min(6, stackTraceElementArray.length); ++n5) {
                            stringBuilder.append(n5 == 0 ? "" : " <- ").append(stackTraceElementArray[n5].getClassName()).append('.').append(stackTraceElementArray[n5].getMethodName()).append(':').append(stackTraceElementArray[n5].getLineNumber());
                        }
                        stringBuilder.append('\n');
                    }
                    LOG.warning(stringBuilder.toString());
                }
                if (object8 != null) {
                    ++n6;
                }
                long l9 = l8 - l7;
                lArray[n18++] = l9;
                if (l9 < l5) {
                    l5 = l9;
                }
                if (l9 <= l6) continue;
                l6 = l9;
            }
        }
        lArray2[1] = System.nanoTime() - l;
        long l10 = System.nanoTime();
        for (int i = 0; i <= n3; ++i) {
            for (int j = 0; j <= n3; ++j) {
                method.invoke((Object)serverChunkCache, n + j, n2 + i, ChunkStatus.FEATURES, true);
            }
        }
        lArray2[2] = System.nanoTime() - l10;
        long l11 = System.nanoTime();
        for (int i = -1; i <= n3 + 1; ++i) {
            for (int j = -1; j <= n3 + 1; ++j) {
                method.invoke((Object)serverChunkCache, n + j, n2 + i, ChunkStatus.INITIALIZE_LIGHT, true);
            }
        }
        long l12 = System.nanoTime();
        for (int i = -1; i <= n3 + 1; ++i) {
            for (int j = -1; j <= n3 + 1; ++j) {
                method.invoke((Object)serverChunkCache, n + j, n2 + i, ChunkStatus.LIGHT, true);
            }
        }
        lArray2[3] = System.nanoTime() - l11;
        LOG.info(String.format("[syncgen] light split: INIT_LIGHT=%dms LIGHT=%dms (%d chunks)", (l12 - l11) / 1000000L, (System.nanoTime() - l12) / 1000000L, (n3 + 3) * (n3 + 3)));
        long l13 = System.nanoTime();
        for (int i = 0; i <= n3; ++i) {
            for (int j = 0; j <= n3; ++j) {
                method.invoke((Object)serverChunkCache, n + j, n2 + i, ChunkStatus.FULL, true);
            }
        }
        lArray2[4] = System.nanoTime() - l13;
        long l14 = System.nanoTime();
        for (int i = -8; i <= n3 + 8; ++i) {
            for (int j = -8; j <= n3 + 8; ++j) {
                method2.invoke((Object)serverChunkCache, TicketType.FORCED, new ChunkPos(n + j, n2 + i), n10);
            }
        }
        lArray2[0] = System.nanoTime() - l14;
        if (WARM_DONE.get() > 0L && !"0".equals(System.getenv("CRUS_SYNC_WARMLIGHT"))) {
            try {
                Class<?> clazz = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
                Method method10 = clazz.getMethod("getTicketLevel", ChunkStatus.class);
                n5 = (Integer)method10.invoke(null, ChunkStatus.FEATURES);
                int n19 = (Integer)method10.invoke(null, ChunkStatus.LIGHT);
                for (int n20 : new int[]{n5, n19}) {
                    for (int i = -1; i <= n3 + 1; ++i) {
                        for (n4 = -1; n4 <= n3 + 1; ++n4) {
                            method2.invoke((Object)serverChunkCache, TicketType.FORCED, new ChunkPos(n + n4, n2 + i), n20);
                        }
                    }
                }
            }
            catch (Throwable throwable) {
                LOG.info("[syncgen] warm ticket cleanup failed: " + String.valueOf(throwable));
            }
        }
        if (thread != null) {
            WATCH_ON = false;
        }
        long l15 = (System.nanoTime() - l) / 1000000L;
        n5 = (n3 + 1) * (n3 + 1);
        double d = (double)l15 / (double)n5;
        long[] lArray3 = Arrays.copyOf(lArray, n18);
        Arrays.sort(lArray3);
        StringBuilder stringBuilder = new StringBuilder();
        for (int n20 = 0; n20 < Math.min(12, n18); ++n20) {
            stringBuilder.append(String.format("%.1f ", (double)lArray[n20] / 1000000.0));
        }
        String string = String.format("p50=%.2f p90=%.2f p99=%.2f first12=[%s]", (double)lArray3[n18 / 2] / 1000000.0, (double)lArray3[n18 * 9 / 10] / 1000000.0, (double)lArray3[n18 * 99 / 100] / 1000000.0, stringBuilder);
        StringBuilder stringBuilder2 = new StringBuilder();
        for (n4 = 1; n4 <= 4; ++n4) {
            stringBuilder2.append(String.format("%s=%dms ", stringArray[n4], lArray2[n4] / 1000000L));
        }
        LOG.info(String.format("[syncgen] %s rect[%d..%d,%d..%d] ok=%d wall=%dms per-chunk=%.2fms min=%.2f max=%.2f waves=[%s] %s", world.getName(), n, n + n3, n2, n2 + n3, n6, l15, d, (double)l5 / 1000000.0, (double)l6 / 1000000.0, stringBuilder2, string));
        return String.format("syncgen ok=%d wall=%dms per-chunk=%.2fms min=%.2fms max=%.2fms", n6, l15, d, (double)l5 / 1000000.0, (double)l6 / 1000000.0);
    }

    private static /* synthetic */ void lambda$driveWaves2$2(boolean bl, int n, int n2, boolean[] blArray, World world, int n3, int n4, boolean[] blArray2, boolean[] blArray3, boolean bl2, boolean[] blArray4) {
        try {
            Object object = CoverStage.pumpStatusTerrain();
            Object object2 = CoverStage.pumpStatusFeatures();
            Object object3 = CoverStage.pumpStatusLight();
            Object object4 = CoverStage.pumpPrioHighest();
            if (object == null && object2 == null && object3 == null) {
                return;
            }
            boolean bl3 = bl && object != null && !"0".equals(System.getenv("CRUS_PUMP_RING"));
            int n5 = bl3 ? -1 : 0;
            int n6 = bl3 ? n + 1 : n;
            for (int i = n5; i <= n6; ++i) {
                for (int j = n5; j <= n6; ++j) {
                    int n7 = (i + 1) * n2 + (j + 1);
                    if (bl && object != null && !blArray[n7]) {
                        CoverStage.pumpChunk(world, n3 + j, n4 + i, object, object4);
                    }
                    if (i >= 0 && i <= n && j >= 0 && j <= n) {
                        if (object2 != null && !blArray2[n7]) {
                            CoverStage.pumpChunk(world, n3 + j, n4 + i, object2, object4);
                        }
                        if (object3 == null || blArray3[n7]) continue;
                        CoverStage.pumpChunk(world, n3 + j, n4 + i, object3, object4);
                        continue;
                    }
                    if (!bl2 || !blArray4[1] || object3 == null || blArray3[n7]) continue;
                    CoverStage.pumpChunk(world, n3 + j, n4 + i, object3, object4);
                }
            }
        }
        catch (Throwable throwable) {
            throw new RuntimeException(throwable);
        }
    }
}

