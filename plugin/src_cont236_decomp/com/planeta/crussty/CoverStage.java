/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.Bukkit
 *  org.bukkit.World
 *  org.bukkit.plugin.Plugin
 *  org.bukkit.plugin.java.JavaPlugin
 *  org.bukkit.scheduler.BukkitTask
 */
package com.planeta.crussty;

import com.planeta.crussty.DecoStats;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class CoverStage {
    public static final String ENV_STAGE = "CRUS_COVER_STAGE";
    public static final String ENV_PRIO = "CRUS_COVER_PRIO";
    public static final boolean DEEP = "1".equals(System.getenv("CRUS_COVER_DEEP") == null ? "" : System.getenv("CRUS_COVER_DEEP").trim());
    private static final Logger LOG = Logger.getLogger("CrusstyGen");
    private static final int SS_RING = 11;
    private static final int BIOMES_RING = 3;
    private static final int TERRAIN_RING = 2;
    private static volatile boolean ready;
    private static volatile boolean broken;
    private static final Object INIT_LOCK;
    private static Method mGetHandle;
    private static Method mGetScheduler;
    private static Method mBegin;
    private static Method mSetPriority;
    private static volatile Object PUMP_SCHED;
    private static volatile World PUMP_SCHED_WORLD;
    private static Object ST_SS;
    private static Object TICKET_TYPE;
    private static Method mTicketLevel;
    private static Field mHolderMgrField;
    private static Method mAddTicket;
    private static Method mRemoveTicket;
    private static Method mProcessTickets;
    private static Method mGetHolder;
    private static Object STAGED_MGR;
    private static ArrayList<long[]> STAGED_TICKETS;
    private static volatile boolean STAGED_ACTIVE;
    private static boolean[] pendingTicketed;
    private static final AtomicLong TICKET_IDS;
    private static Object ST_BIOMES;
    private static Object ST_TERRAIN;
    private static Object ST_FEATURES;
    private static Object ST_LIGHT;
    private static Object PRIO;
    private static Object PRIO_LOW;
    private static Object PRIO_HIGH;
    private static Object PRIO_HIGHEST;
    private static Object ST_FULL;
    private static Method mSchedLoad;
    static final AtomicLong SCHED_DONE;
    static final AtomicLong SCHED_EXPECTED;
    static final AtomicLong SCHED_T0;
    static final AtomicLong SCHED_LAST;
    static final AtomicLong SCHED_FULL;
    static final AtomicLong FULL_WALL_DONE;
    static volatile BukkitTask FULL_POLL;
    private static volatile JavaPlugin PLUGIN;
    private static volatile BukkitTask TIMER;
    private static volatile int[] pendingX;
    private static volatile int[] pendingZ;
    private static volatile Object[] pendingStatus;
    private static volatile boolean[] pendingDone;
    private static volatile int attemptsLeft;
    private static volatile World stageWorld;
    private static volatile int winRx;
    private static volatile int winRz;
    private static volatile int winN;
    private static final AtomicLong STAGED_SS;
    private static final AtomicLong STAGED_BIOMES;
    private static final AtomicLong STAGED_TERRAIN;
    private static final AtomicLong ATTEMPTS;
    private static final AtomicLong DEMOTED;
    private static volatile boolean demoted;
    private static volatile String lastStage;
    private static final AtomicLong STAGED_DONE;
    private static final int DEMOTE_RING = 5;
    private static volatile boolean SYNC_INTERIOR;
    private static volatile boolean META_INTERIOR;

    private static int odOf(int n, int n2) {
        int n3 = n < winRx ? winRx - n : Math.max(0, n - (winRx + winN));
        int n4 = n2 < winRz ? winRz - n2 : Math.max(0, n2 - (winRz + winN));
        return Math.max(n3, n4);
    }

    private CoverStage() {
    }

    public static boolean enabled() {
        return CoverStage.stage() > 0;
    }

    private static int stage() {
        try {
            return Integer.parseInt(System.getenv(ENV_STAGE).trim());
        }
        catch (Throwable throwable) {
            return 0;
        }
    }

    private static String prioName() {
        String string = System.getenv(ENV_PRIO);
        return string != null && !string.isBlank() ? string.trim() : "LOW";
    }

    public static void onWindowArmed(JavaPlugin javaPlugin, World world, int n, int n2, int n3) {
        CoverStage.onWindowArmed(javaPlugin, world, n, n2, n3, false);
    }

    public static void onWindowArmed(JavaPlugin javaPlugin, World world, int n, int n2, int n3, boolean bl) {
        PLUGIN = javaPlugin;
        SYNC_INTERIOR = bl;
        try {
            String string = System.getenv("CRUS_COVER_INTERIOR");
            META_INTERIOR = string != null && "1".equals(string.trim());
        }
        catch (Throwable throwable) {
            META_INTERIOR = false;
        }
        CoverStage.cancelTimer();
        if (!bl && STAGED_ACTIVE && pendingDone != null && winRx == n && winRz == n2 && winN == n3) {
            LOG.info("[cover-stage] re-arm for the same rect skipped (staging already dispatched)");
            return;
        }
        pendingTicketed = null;
        attemptsLeft = 100;
        int n4 = CoverStage.stage();
        if (n4 > 0 && world != null) {
            winRx = n;
            winRz = n2;
            winN = n3;
            demoted = false;
            if (!CoverStage.initHandles()) {
                lastStage = "broken (reflection init failed)";
            } else {
                int n5;
                ArrayList<int[]> arrayList = new ArrayList<int[]>();
                ArrayList<Object[]> arrayList2 = new ArrayList<Object[]>();
                int n6 = 0;
                int n7 = 0;
                int n8 = 0;
                for (int i = -11; i <= n3 + 11; ++i) {
                    for (int j = -11; j <= n3 + 11; ++j) {
                        Object object;
                        int n9;
                        int n10 = j < 0 ? -j : Math.max(0, j - n3);
                        n5 = Math.max(n10, n9 = i < 0 ? -i : Math.max(0, i - n3));
                        if (n5 > 11 || n5 == 0 && !bl && !META_INTERIOR) continue;
                        if (n5 == 0) {
                            if (n4 >= 2) {
                                object = ST_BIOMES;
                                ++n7;
                            } else {
                                object = ST_SS;
                                ++n6;
                            }
                        } else if (n4 >= 6 && n5 <= 2) {
                            object = ST_LIGHT;
                            ++n6;
                        } else if (n4 >= 5 && n5 <= 1) {
                            object = ST_FEATURES;
                            ++n6;
                        } else {
                            if (n5 == 0) continue;
                            if (DEEP && n4 >= 2 && n5 <= 3) {
                                object = ST_SS;
                                ++n6;
                            } else if (n4 >= 2 && n5 <= 2) {
                                object = ST_TERRAIN;
                                ++n8;
                            } else if (n4 >= 2 && n5 <= 3) {
                                object = ST_BIOMES;
                                ++n7;
                            } else {
                                object = ST_SS;
                                ++n6;
                            }
                        }
                        arrayList.add(new int[]{n + j, n2 + i});
                        arrayList2.add(new Object[]{object});
                    }
                }
                int[] nArray = new int[arrayList.size()];
                int[] nArray2 = new int[arrayList.size()];
                Object[] objectArray = new Object[arrayList.size()];
                boolean[] blArray = new boolean[arrayList.size()];
                for (n5 = 0; n5 < arrayList.size(); ++n5) {
                    nArray[n5] = ((int[])arrayList.get(n5))[0];
                    nArray2[n5] = ((int[])arrayList.get(n5))[1];
                    objectArray[n5] = ((Object[])arrayList2.get(n5))[0];
                }
                pendingX = nArray;
                pendingZ = nArray2;
                pendingStatus = objectArray;
                pendingDone = blArray;
                stageWorld = world;
                attemptsLeft = 25;
                STAGED_SS.set(0L);
                STAGED_BIOMES.set(0L);
                STAGED_TERRAIN.set(0L);
                STAGED_DONE.set(0L);
                ATTEMPTS.set(0L);
                lastStage = "armed stage=" + n4 + (META_INTERIOR ? " meta-interior=1" : "") + " prio=" + CoverStage.prioName() + " targets=" + arrayList.size() + " (ss=" + n6 + " biomes=" + n7 + " terrain=" + n8 + ")";
                LOG.info("[cover-stage] " + lastStage);
                if (blArray.length != 0) {
                    TIMER = javaPlugin.getServer().getScheduler().runTaskTimer((Plugin)javaPlugin, CoverStage::attempt, 2L, 2L);
                }
            }
        } else {
            lastStage = "off (stage=" + n4 + ")";
        }
    }

    private static void attempt() {
        int[] nArray = pendingX;
        int[] nArray2 = pendingZ;
        Object[] objectArray = pendingStatus;
        boolean[] blArray = pendingDone;
        World world = stageWorld;
        if (nArray != null && nArray2 != null && blArray != null && world != null) {
            if (attemptsLeft-- <= 0) {
                LOG.info("[cover-stage] give-up after staging attempts: " + CoverStage.statsLine());
                CoverStage.cancelTimer();
            } else {
                Object object = CoverStage.schedulerFor(world);
                if (object != null) {
                    int n;
                    int n2;
                    int n3;
                    int n4;
                    ATTEMPTS.incrementAndGet();
                    int n5 = winRx;
                    int n6 = winRz;
                    int n7 = winN;
                    if (CoverStage.stage() >= 3 && !demoted) {
                        demoted = true;
                        n4 = 0;
                        try {
                            for (n3 = -5; n3 <= n7 + 5; ++n3) {
                                for (n2 = -5; n2 <= n7 + 5; ++n2) {
                                    int n8 = n2 < 0 ? -n2 : Math.max(0, n2 - n7);
                                    int n9 = Math.max(n8, n = n3 < 0 ? -n3 : Math.max(0, n3 - n7));
                                    if (n9 == 0 || n9 > 5) continue;
                                    mSetPriority.invoke(object, n5 + n2, n6 + n3, PRIO_LOW);
                                    ++n4;
                                }
                            }
                            DEMOTED.set(n4);
                            LOG.info("[cover-stage] margin demotion pass: " + n4 + " chunks -> LOW");
                        }
                        catch (Throwable throwable) {
                            broken = true;
                            CoverStage.cancelTimer();
                            LOG.warning("[cover-stage] demotion invoke failed, lever disabled: " + String.valueOf(CoverStage.root(throwable)));
                            return;
                        }
                    }
                    if (CoverStage.stage() >= 4) {
                        n4 = 0;
                        try {
                            for (n3 = 0; n3 <= n7; ++n3) {
                                for (n2 = 0; n2 <= n7; ++n2) {
                                    mSetPriority.invoke(object, n5 + n2, n6 + n3, PRIO_HIGH);
                                    ++n4;
                                }
                            }
                        }
                        catch (Throwable throwable) {
                            broken = true;
                            CoverStage.cancelTimer();
                            LOG.warning("[cover-stage] promotion invoke failed, lever disabled: " + String.valueOf(CoverStage.root(throwable)));
                            return;
                        }
                    }
                    n4 = 0;
                    Object object2 = null;
                    boolean[] blArray2 = pendingTicketed;
                    ArrayList<long[]> arrayList = new ArrayList<long[]>();
                    try {
                        Object object3;
                        object2 = mHolderMgrField.get(object);
                        if (blArray2 == null || blArray2.length != nArray.length) {
                            pendingTicketed = blArray2 = new boolean[nArray.length];
                        }
                        for (n = 0; n < nArray.length; ++n) {
                            Object object4;
                            if (blArray[n] || blArray2[n] || (object4 = mGetHolder.invoke(object2, nArray[n], nArray2[n])) != null) continue;
                            object3 = objectArray[n];
                            int n10 = (Integer)mTicketLevel.invoke(null, object3);
                            long l = TICKET_IDS.incrementAndGet();
                            mAddTicket.invoke(object2, TICKET_TYPE, nArray[n], nArray2[n], n10, l);
                            arrayList.add(new long[]{nArray[n], nArray2[n], n10, l});
                            blArray2[n] = true;
                        }
                        if (!arrayList.isEmpty()) {
                            STAGED_MGR = object2;
                            if (STAGED_TICKETS == null) {
                                STAGED_TICKETS = arrayList;
                            } else {
                                STAGED_TICKETS.addAll(arrayList);
                            }
                            STAGED_ACTIVE = true;
                            DecoStats.diagLine("stage rect[" + winRx + "," + winRz + "," + winN + "] tickets=" + arrayList.size());
                            mProcessTickets.invoke(object2, new Object[0]);
                        }
                        for (n = 0; n < nArray.length; ++n) {
                            if (blArray[n]) continue;
                            Object object5 = CoverStage.stage() >= 5 && CoverStage.odOf(nArray[n], nArray2[n]) <= 1 ? PRIO_HIGH : PRIO;
                            object3 = mBegin.invoke(object, nArray[n], nArray2[n], objectArray[n], object5);
                            if (Boolean.TRUE.equals(object3)) {
                                blArray[n] = true;
                                if (objectArray[n] == ST_TERRAIN) {
                                    STAGED_TERRAIN.incrementAndGet();
                                    continue;
                                }
                                if (objectArray[n] == ST_BIOMES) {
                                    STAGED_BIOMES.incrementAndGet();
                                    continue;
                                }
                                STAGED_SS.incrementAndGet();
                                continue;
                            }
                            ++n4;
                        }
                    }
                    catch (Throwable throwable) {
                        broken = true;
                        CoverStage.cancelTimer();
                        LOG.warning("[cover-stage] staging invoke failed, lever disabled: " + String.valueOf(CoverStage.root(throwable)));
                        return;
                    }
                    if (n4 == 0) {
                        lastStage = "staged prio=" + CoverStage.prioName() + " ss=" + STAGED_SS.get() + " biomes=" + STAGED_BIOMES.get() + " terrain=" + STAGED_TERRAIN.get() + " attempts=" + ATTEMPTS.get();
                        LOG.info("[cover-stage] " + lastStage);
                        CoverStage.cancelTimer();
                    }
                }
            }
        } else {
            CoverStage.cancelTimer();
        }
    }

    private static void cancelTimer() {
        BukkitTask bukkitTask = TIMER;
        TIMER = null;
        if (bukkitTask != null) {
            try {
                bukkitTask.cancel();
            }
            catch (Throwable throwable) {
                // empty catch block
            }
        }
    }

    public static void directArm(JavaPlugin javaPlugin, World world, int n, int n2, int n3) {
        PLUGIN = javaPlugin;
        if (!CoverStage.initHandles()) {
            lastStage = "broken (reflection init failed)";
        } else {
            SCHED_EXPECTED.set((long)(n3 + 1) * (long)(n3 + 1));
            SCHED_DONE.set(0L);
            Bukkit.getScheduler().runTask((Plugin)javaPlugin, () -> {
                try {
                    Object object2 = CoverStage.schedulerFor(world);
                    if (object2 == null) {
                        LOG.warning("[schedarm] scheduler resolve failed");
                        return;
                    }
                    long l = System.nanoTime();
                    Consumer<Object> consumer = object -> SCHED_DONE.incrementAndGet();
                    for (int i = 0; i <= n3; ++i) {
                        for (int j = 0; j <= n3; ++j) {
                            mSchedLoad.invoke(object2, n + j, n2 + i, Boolean.TRUE, ST_FULL, Boolean.FALSE, PRIO_HIGHEST, consumer);
                        }
                    }
                    SCHED_T0.set(l);
                    Object object3 = null;
                    try {
                        object3 = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
                    }
                    catch (Throwable throwable) {
                        // empty catch block
                    }
                    Object[] objectArray = new Object[]{object3};
                    int[][] nArrayArray = new int[(n3 + 1) * (n3 + 1)][];
                    int n4 = 0;
                    for (int i = 0; i <= n3; ++i) {
                        for (int j = 0; j <= n3; ++j) {
                            nArrayArray[n4++] = new int[]{n + j, n2 + i};
                        }
                    }
                    FULL_POLL = Bukkit.getScheduler().runTaskTimer((Plugin)javaPlugin, () -> {
                        try {
                            Method method = objectArray[0].getClass().getMethod("getChunk", Integer.TYPE, Integer.TYPE);
                            int n = 0;
                            for (int[] nArray2 : nArrayArray) {
                                if (method.invoke(objectArray[0], nArray2[0], nArray2[1]) == null) continue;
                                ++n;
                            }
                            SCHED_FULL.set(n);
                            if (n >= nArrayArray.length) {
                                SCHED_LAST.set(System.nanoTime());
                                BukkitTask bukkitTask = FULL_POLL;
                                if (bukkitTask != null) {
                                    bukkitTask.cancel();
                                    FULL_POLL = null;
                                }
                                LOG.info(String.format("[schedarm] FULL wall=%dms per-chunk=%.2f over %d chunks", (SCHED_LAST.get() - SCHED_T0.get()) / 1000000L, (double)(SCHED_LAST.get() - SCHED_T0.get()) / 1000000.0 / (double)nArrayArray.length, nArrayArray.length));
                                FULL_WALL_DONE.set(1L);
                                CoverStage.releaseStaged();
                            }
                        }
                        catch (Throwable throwable) {
                            LOG.warning("[schedarm] poll failed: " + String.valueOf(throwable));
                        }
                    }, 1L, 1L);
                    lastStage = "directArm submitted " + SCHED_EXPECTED.get() + " FULL chains";
                    LOG.info("[schedarm] " + lastStage);
                }
                catch (Throwable throwable) {
                    broken = true;
                    LOG.warning("[schedarm] burst failed: " + String.valueOf(throwable));
                }
            });
        }
    }

    public static String schedStat() {
        long l = SCHED_T0.get();
        long l2 = SCHED_LAST.get();
        long l3 = l > 0L && l2 > l && FULL_WALL_DONE.get() > 0L ? (l2 - l) / 1000000L : -1L;
        return "schedarm done=" + SCHED_DONE.get() + "/" + SCHED_EXPECTED.get() + " full=" + SCHED_FULL.get() + "/" + SCHED_EXPECTED.get() + " wall=" + l3 + "ms per-chunk=" + (l3 > 0L ? String.format("%.2f", (double)l3 / (double)SCHED_EXPECTED.get()) : "-");
    }

    public static String statsLine() {
        StringBuilder stringBuilder = new StringBuilder("[cover-stage stage=").append(CoverStage.stage());
        if (broken) {
            stringBuilder.append(" BROKEN");
        }
        stringBuilder.append(' ').append(lastStage);
        if (DEMOTED.get() > 0L) {
            stringBuilder.append(" demoted=").append(DEMOTED.get());
        }
        return stringBuilder.append(']').toString();
    }

    public static void reset() {
        CoverStage.cancelTimer();
        lastStage = "reset";
        DEMOTED.set(0L);
        demoted = false;
    }

    public static int[] stagedRect() {
        if (!STAGED_ACTIVE) {
            return null;
        }
        return new int[]{winRx, winRz, winN};
    }

    public static void releaseStaged() {
        ArrayList arrayList = STAGED_TICKETS;
        if (!STAGED_ACTIVE && (arrayList == null || arrayList.isEmpty())) {
            return;
        }
        Object object = STAGED_MGR;
        if (object != null && mRemoveTicket != null && TICKET_TYPE != null) {
            int n = 0;
            for (long[] lArray : arrayList != null ? arrayList : new ArrayList(0)) {
                try {
                    mRemoveTicket.invoke(object, TICKET_TYPE, (int)lArray[0], (int)lArray[1], (int)lArray[2], lArray[3]);
                    ++n;
                }
                catch (Throwable throwable) {}
            }
            try {
                mProcessTickets.invoke(object, new Object[0]);
                LOG.info("[cover-stage] released " + n + " staging tickets");
            }
            catch (Throwable throwable) {
                // empty catch block
            }
        }
        STAGED_TICKETS = null;
        STAGED_ACTIVE = false;
    }

    public static Object pumpStatusFeatures() {
        CoverStage.initHandles();
        return ST_FEATURES;
    }

    public static Object pumpStatusTerrain() {
        CoverStage.initHandles();
        return ST_TERRAIN;
    }

    public static Object pumpStatusLight() {
        CoverStage.initHandles();
        return ST_LIGHT;
    }

    public static Object pumpPrioHighest() {
        CoverStage.initHandles();
        return PRIO_HIGHEST;
    }

    public static void processTickets(World world) {
        if (broken || !CoverStage.initHandles()) {
            return;
        }
        try {
            Object object;
            Object object2;
            Object object3 = object2 = world == PUMP_SCHED_WORLD ? PUMP_SCHED : null;
            if (object2 == null) {
                object2 = CoverStage.schedulerFor(world);
                if (object2 == null) {
                    return;
                }
                PUMP_SCHED = object2;
                PUMP_SCHED_WORLD = world;
            }
            if ((object = mHolderMgrField.get(object2)) != null) {
                mProcessTickets.invoke(object, new Object[0]);
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
    }

    public static boolean pumpChunk(World world, int n, int n2, Object object, Object object2) {
        if (world == null || object == null || object2 == null) {
            return false;
        }
        if (!CoverStage.initHandles()) {
            return false;
        }
        try {
            Object object3;
            Object object4 = object3 = world == PUMP_SCHED_WORLD ? PUMP_SCHED : null;
            if (object3 == null) {
                object3 = CoverStage.schedulerFor(world);
                if (object3 == null) {
                    return false;
                }
                PUMP_SCHED = object3;
                PUMP_SCHED_WORLD = world;
            }
            Object object5 = mBegin.invoke(object3, n, n2, object, object2);
            return Boolean.TRUE.equals(object5);
        }
        catch (Throwable throwable) {
            return false;
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static boolean initHandles() {
        if (ready) {
            return true;
        }
        if (broken) {
            return false;
        }
        Object object = INIT_LOCK;
        synchronized (object) {
            if (ready) {
                return true;
            }
            if (broken) {
                return false;
            }
            try {
                Class<?> clazz = Class.forName("org.bukkit.craftbukkit.CraftWorld");
                mGetHandle = clazz.getMethod("getHandle", new Class[0]);
                Class<?> clazz2 = mGetHandle.getReturnType();
                Method method = null;
                for (Method genericDeclaration2 : clazz2.getMethods()) {
                    if (!genericDeclaration2.getName().equals("moonrise$getChunkTaskScheduler") || genericDeclaration2.getParameterCount() != 0) continue;
                    method = genericDeclaration2;
                    break;
                }
                if (method == null) {
                    throw new NoSuchMethodException("ServerLevel.moonrise$getChunkTaskScheduler not found");
                }
                method.setAccessible(true);
                mGetScheduler = method;
                Class<?> clazz3 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
                Class<?> clazz4 = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus");
                Class<?> clazz5 = Class.forName("ca.spottedleaf.concurrentutil.util.Priority");
                mBegin = clazz3.getMethod("beginChunkLoadForNonFullSync", Integer.TYPE, Integer.TYPE, clazz4, clazz5);
                mBegin.setAccessible(true);
                mSetPriority = clazz3.getMethod("setPriority", Integer.TYPE, Integer.TYPE, clazz5);
                mSetPriority.setAccessible(true);
                TICKET_TYPE = clazz3.getField("CHUNK_LOAD").get(null);
                mTicketLevel = clazz3.getMethod("getTicketLevel", clazz4);
                mHolderMgrField = clazz3.getDeclaredField("chunkHolderManager");
                mHolderMgrField.setAccessible(true);
                Class<?> clazz6 = mHolderMgrField.getType();
                Object object2 = clazz6.getMethods();
                int n = ((Method[])object2).length;
                for (int i = 0; i < n; ++i) {
                    Method method2 = object2[i];
                    if (method2.getParameterCount() != 5 || method2.getParameterTypes()[1] != Integer.TYPE || method2.getParameterTypes()[2] != Integer.TYPE || method2.getParameterTypes()[3] != Integer.TYPE) continue;
                    if (method2.getName().equals("addTicketAtLevel")) {
                        mAddTicket = method2;
                        continue;
                    }
                    if (!method2.getName().equals("removeTicketAtLevel")) continue;
                    mRemoveTicket = method2;
                }
                if (mAddTicket == null || mRemoveTicket == null) {
                    throw new NoSuchMethodException("ChunkHolderManager add/removeTicketAtLevel(int,int,int,T) not found");
                }
                mProcessTickets = clazz6.getMethod("processTicketUpdates", new Class[0]);
                mGetHolder = clazz6.getMethod("getChunkHolder", Integer.TYPE, Integer.TYPE);
                ST_SS = clazz4.getField("STRUCTURE_STARTS").get(null);
                ST_BIOMES = clazz4.getField("BIOMES").get(null);
                ST_TERRAIN = clazz4.getField("TERRAIN").get(null);
                ST_FEATURES = clazz4.getField("FEATURES").get(null);
                ST_LIGHT = clazz4.getField("LIGHT").get(null);
                PRIO = object2 = Enum.valueOf(clazz5, CoverStage.prioName());
                PRIO_LOW = Enum.valueOf(clazz5, "LOW");
                PRIO_HIGH = Enum.valueOf(clazz5, "HIGH");
                PRIO_HIGHEST = Enum.valueOf(clazz5, "HIGHEST");
                ST_FULL = clazz4.getField("FULL").get(null);
                mSchedLoad = clazz3.getMethod("scheduleChunkLoad", Integer.TYPE, Integer.TYPE, Boolean.TYPE, clazz4, Boolean.TYPE, clazz5, Consumer.class);
                mSchedLoad.setAccessible(true);
                ready = true;
                LOG.info("[cover-stage] bridge ready (prio=" + CoverStage.prioName() + ")");
            }
            catch (Throwable throwable) {
                broken = true;
                LOG.warning("[cover-stage] bridge unavailable (vanilla timing stays): " + String.valueOf(CoverStage.root(throwable)));
            }
            return ready;
        }
    }

    private static Object schedulerFor(World world) {
        try {
            Object object = mGetHandle.invoke((Object)world, new Object[0]);
            return mGetScheduler.invoke(object, new Object[0]);
        }
        catch (Throwable throwable) {
            broken = true;
            LOG.warning("[cover-stage] scheduler lookup failed, lever disabled: " + String.valueOf(CoverStage.root(throwable)));
            return null;
        }
    }

    private static Throwable root(Throwable throwable) {
        Throwable throwable2;
        for (throwable2 = throwable; throwable2.getCause() != null && throwable2.getCause() != throwable2; throwable2 = throwable2.getCause()) {
        }
        return throwable2;
    }

    static {
        INIT_LOCK = new Object();
        TICKET_IDS = new AtomicLong();
        SCHED_DONE = new AtomicLong();
        SCHED_EXPECTED = new AtomicLong();
        SCHED_T0 = new AtomicLong();
        SCHED_LAST = new AtomicLong();
        SCHED_FULL = new AtomicLong();
        FULL_WALL_DONE = new AtomicLong();
        STAGED_SS = new AtomicLong();
        STAGED_BIOMES = new AtomicLong();
        STAGED_TERRAIN = new AtomicLong();
        ATTEMPTS = new AtomicLong();
        DEMOTED = new AtomicLong();
        lastStage = "never armed";
        STAGED_DONE = new AtomicLong(0L);
        SYNC_INTERIOR = false;
        META_INTERIOR = false;
    }
}

