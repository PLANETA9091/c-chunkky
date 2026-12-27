package com.planeta.crussty;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;

/**
 * cont-236 deco-order surgery: frozen live-state snapshot for the survive
 * channel and all native deco reads.
 *
 * At the first window deco (runChunk after /crusgenstats window arm) the
 * rect+ring1 chunk sections and heightmaps are captured once, pre-deco.
 * Native reads served from the capture become schedule-independent:
 *   - decoSnapSection / decoSnapSectionRange -> cached wire bytes
 *   - decoHeightmaps                          -> cached height arrays
 *   - wouldSurvive (via wrapped LevelReader)  -> cached block states
 * The chunk currently being decorated is always served LIVE (its own
 * earlier features must stay visible). Kill-switch: CRUS_DECO_FROZEN=0.
 */
public final class FrozenCache {
    static final Logger LOG = Logger.getLogger("CrusstyGen");
    static final boolean ON;
    static volatile boolean captured;
    static volatile boolean broken;
    static boolean diag;
    static final Object CAP_LOCK = new Object();
    static final ThreadLocal<int[]> CURRENT = new ThreadLocal<int[]>();

    static final class Sec {
        byte[] wire;
        BlockState[] pal;
        int bits;
        long[] raw;
        int palSize;
        int sy;
    }

    static final ConcurrentHashMap<Long, HashMap<Integer, Sec>> SECS = new ConcurrentHashMap<Long, HashMap<Integer, Sec>>();
    static final ConcurrentHashMap<Long, int[]> HMS = new ConcurrentHashMap<Long, int[]>();
    static int minX;
    static int minZ;
    static int maxX;
    static int maxZ;
    static int minSecY;
    static int nSecs;
    static int secCount;

    static Field F_STORAGE;
    static Field F_PALETTE;
    static Field F_BIOMES;
    static Heightmap.Types[] HM_TYPES;
    static Method M_stateMeta;
    static Method M_stateFullString;
    static Method M_snapBuf;
    static Method M_copyLongs;
    static Method M_biomeKey;
    static Object firstDriver;

    static {
        System.err.println("[CrusstyGen] [frozen236] static init begins");
        boolean on = true;
        try {
            String v = System.getenv("CRUS_DECO_FROZEN");
            if (v != null && v.trim().equals("0")) {
                on = false;
            }
        } catch (Throwable t) {
            // env read failed: stay on
        }
        ON = on;
        try {
            diag = System.getenv("CRUS_DECO_FROZEN_DIAG") != null;
        } catch (Throwable t) {
            diag = false;
        }
        if (ON) {
            try {
                java.lang.reflect.Field tmp;
                tmp = DecoDriver.class.getDeclaredField("F_STORAGE");
                tmp.setAccessible(true);
                F_STORAGE = (Field)tmp.get(null);
                F_STORAGE.setAccessible(true);
                tmp = DecoDriver.class.getDeclaredField("F_PALETTE");
                tmp.setAccessible(true);
                F_PALETTE = (Field)tmp.get(null);
                F_PALETTE.setAccessible(true);
                tmp = DecoDriver.class.getDeclaredField("F_BIOMES");
                tmp.setAccessible(true);
                F_BIOMES = (Field)tmp.get(null);
                F_BIOMES.setAccessible(true);
                tmp = DecoDriver.class.getDeclaredField("TYPES");
                tmp.setAccessible(true);
                HM_TYPES = (Heightmap.Types[])tmp.get(null);
                M_stateMeta = DecoDriver.class.getDeclaredMethod("stateMeta", BlockState.class);
                M_stateMeta.setAccessible(true);
                M_stateFullString = DecoDriver.class.getDeclaredMethod("stateFullString", BlockState.class);
                M_stateFullString.setAccessible(true);
                M_snapBuf = DecoDriver.class.getDeclaredMethod("snapBuf", int.class);
                M_snapBuf.setAccessible(true);
                M_copyLongs = DecoDriver.class.getDeclaredMethod("copyLongs", ByteBuffer.class, long[].class);
                M_copyLongs.setAccessible(true);
                M_biomeKey = DecoDriver.class.getDeclaredMethod("biomeKey", Biome.class);
                M_biomeKey.setAccessible(true);
            } catch (Throwable t) {
                broken = true;
                System.err.println("[CrusstyGen] [frozen236] REFLECTION INIT FAILED: " + t);
                LOG.warning("[frozen236] reflection init failed, frozen reads disabled: " + t);
            }
        }
        System.err.println("[CrusstyGen] [frozen236] static init done on=" + ON + " broken=" + broken);
    }

    static long key(int cx, int cz) {
        return ((long)cx << 32) | ((long)cz & 0xFFFFFFFFL);
    }

    /** runChunk head hook: remembers the chunk + deco-start capture of itself. */
    public static void runHook(Object driver, WorldGenRegion reg, int cx, int cz) {
        if (!ON || broken) {
            return;
        }
        if (firstDriver == null && driver != null) {
            firstDriver = driver;
        }
        CURRENT.set(new int[]{cx, cz});
        try {
            int[] w = GenStats.windowRect();
            if (w == null) {
                return;
            }
        } catch (Throwable t) {
            return;
        }
        Long k = key(cx, cz);
        if (SECS.containsKey(k) || reg == null) {
            return;
        }
        synchronized (CAP_LOCK) {
            if (SECS.containsKey(k)) {
                return;
            }
            try {
                long t0 = System.nanoTime();
                ChunkAccess ca = reg.getChunk(cx, cz);
                if (minSecY == Integer.MIN_VALUE) {
                    minSecY = reg.getMinSectionY();
                    nSecs = reg.getSectionsCount();
                }
                captureChunk(ca, cx, cz);
                chunksCaptured.incrementAndGet();
                long us = (System.nanoTime() - t0) / 1000L;
                if (diag || chunksCaptured.get() == 1L) {
                    LOG.info("[frozen236] deco-start capture " + cx + "," + cz + " secs=" + secCount
                        + " total_chunks=" + chunksCaptured.get() + " (" + us + "us)");
                }
            } catch (Throwable t) {
                broken = true;
                LOG.warning("[frozen236] capture failed at " + cx + "," + cz + ", deco continues unfrozen: " + t);
            }
        }
    }

    static Method M_regionHandle;

    static {
        try {
            M_regionHandle = Class.forName("org.bukkit.craftbukkit.generator.CraftLimitedRegion")
                .getMethod("getHandle");
            M_regionHandle.setAccessible(true);
        } catch (Throwable t) {
            M_regionHandle = null;
        }
    }

    /** unwrap CraftLimitedRegion -> NMS WorldGenRegion. */
    public static WorldGenRegion regionOf(Object limited) {
        if (limited instanceof WorldGenRegion) {
            return (WorldGenRegion)limited;
        }
        try {
            return M_regionHandle == null ? null : (WorldGenRegion)M_regionHandle.invoke(limited);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * populate head hook: per-chunk deco-start capture. The chunk captures
     * ITS OWN sections + heightmaps from the region center before any of its
     * deco ops run. Later readers of this chunk get this pre-deco view.
     */
    public static void popHook(int cx, int cz) {
        popCalls.incrementAndGet();
        if (popCalls.get() <= 3L) {
            LOG.info("[frozen236] popHook call " + popCalls.get() + " at " + cx + "," + cz
                + " on=" + ON + " broken=" + broken);
        }
        if (!ON || broken) {
            return;
        }
        try {
            int[] w = GenStats.windowRect();
            if (w == null) {
                return;
            }
        } catch (Throwable t) {
            return;
        }
    }

    static final java.util.concurrent.atomic.AtomicLong popCalls = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong chunksCaptured = new java.util.concurrent.atomic.AtomicLong();

    static void captureChunk(ChunkAccess ca, int cx, int cz) {
        HashMap<Integer, Sec> m = new HashMap<Integer, Sec>();
        LevelChunkSection[] secs = ca.getSections();
        int msy = ca.getMinSectionY();
        int nsc = ca.getSectionsCount();
        for (int i = 0; i < secs.length && i < nsc; ++i) {
            LevelChunkSection s = secs[i];
            if (s == null) {
                if (diag) {
                    System.err.println("[CrusstyGen] [frozen236] chunk " + cx + "," + cz + " sec " + i + " null");
                }
                continue;
            }
            Sec sec = captureSection(s, msy + i);
            if (sec != null) {
                m.put(msy + i, sec);
                ++secCount;
            }
        }
        if (diag) {
            System.err.println("[CrusstyGen] [frozen236] chunk " + cx + "," + cz + " sections=" + secs.length
                + " nsc=" + nsc + " msy=" + msy + " cached=" + m.size());
        }
        SECS.put(key(cx, cz), m);
        try {
            Heightmap.Types[] types = HM_TYPES;
            int[] hm = new int[512];
            for (int t = 0; t <= 2; t += 2) {
                int off = t / 2 * 256;
                for (int i = 0; i < 16; ++i) {
                    for (int j = 0; j < 16; ++j) {
                        hm[off + i * 16 + j] = ca.getHeight(types[t], j, i) + 1;
                    }
                }
            }
            HMS.put(key(cx, cz), hm);
        } catch (Throwable t) {
            if (diag) {
                LOG.warning("[frozen236] hm capture missed " + cx + "," + cz + ": " + t);
            }
        }
    }

    /** Mirrors DecoDriver.decoSnapSection0 byte layout exactly. */
    @SuppressWarnings("unchecked")
    static Sec captureSection(LevelChunkSection section, int sy) {
        try {
            ByteBuffer buf = (ByteBuffer)M_snapBuf.invoke(null, 16384);
            buf.order(ByteOrder.LITTLE_ENDIAN);
            buf.clear();
            buf.putInt(sy);
            Sec sec = new Sec();
            sec.sy = sy;
            PalettedContainer<BlockState> pc = section.getStates();
            PalettedContainer.Data data = pc.data;
            BitStorage storage = (BitStorage)F_STORAGE.get(data);
            Palette palette = (Palette)F_PALETTE.get(data);
            int bits = storage.getBits();
            sec.bits = bits;
            ArrayList<String> blockNames = new ArrayList<String>();
            ArrayList<String> fullStrings = new ArrayList<String>();
            HashMap<String, Integer> nameIdx = new HashMap<String, Integer>();
            if (bits == 0 && ((BlockState)palette.valueFor(0)).isAir()) {
                buf.putInt(0);
                buf.putInt(1);
                buf.putShort((short)0);
                buf.putShort((short)1);
                buf.putInt(0);
                blockNames.add("minecraft:air");
                fullStrings.add("minecraft:air");
                sec.pal = new BlockState[]{(BlockState)palette.valueFor(0)};
                sec.raw = new long[0];
                sec.palSize = 1;
            } else {
                long[] raw = storage.getRaw();
                int palSize = palette.getSize();
                buf.putInt(bits);
                buf.putInt(palSize);
                ArrayList<BlockState> pals = new ArrayList<BlockState>(palSize);
                for (int i = 0; i < palSize; ++i) {
                    BlockState bs = (BlockState)palette.valueFor(i);
                    pals.add(bs);
                    Object sm = M_stateMeta.invoke(null, bs);
                    String k = (String)sm.getClass().getMethod("key").invoke(sm);
                    Integer idx = nameIdx.get(k);
                    if (idx == null) {
                        idx = blockNames.size();
                        nameIdx.put(k, idx);
                        blockNames.add(k);
                    }
                    buf.putShort((short)idx.intValue());
                    buf.putShort((short)((Integer)sm.getClass().getMethod("flags").invoke(sm)).intValue());
                    fullStrings.add((String)M_stateFullString.invoke(null, bs));
                }
                buf.putInt(raw.length);
                M_copyLongs.invoke(null, buf, raw);
                sec.pal = pals.toArray(new BlockState[0]);
                sec.raw = raw;
                sec.palSize = palSize;
            }
            PalettedContainer<Holder<Biome>> bc = (PalettedContainer<Holder<Biome>>)F_BIOMES.get(section);
            PalettedContainer.Data bd = bc.data;
            BitStorage bs2 = (BitStorage)F_STORAGE.get(bd);
            Palette bp = (Palette)F_PALETTE.get(bd);
            int bbits = bs2.getBits();
            long[] braw = bs2.getRaw();
            int bsize = bp.getSize();
            buf.putInt(bbits);
            buf.putInt(bsize);
            ArrayList<String> biomeNames = new ArrayList<String>();
            HashMap<String, Integer> bioIdx = new HashMap<String, Integer>();
            for (int i = 0; i < bsize; ++i) {
                Holder<Biome> h = (Holder<Biome>)bp.valueFor(i);
                Biome b = (Biome)h.value();
                String bk = (String)M_biomeKey.invoke(firstDriver, b);
                Integer idx2 = bioIdx.get(bk);
                if (idx2 == null) {
                    idx2 = biomeNames.size();
                    bioIdx.put(bk, idx2);
                    biomeNames.add(bk);
                }
                buf.putShort((short)idx2.intValue());
            }
            buf.putInt(braw.length);
            M_copyLongs.invoke(null, buf, braw);
            buf.putInt(blockNames.size());
            for (String s : blockNames) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                buf.putShort((short)b.length);
                buf.put(b);
            }
            buf.putInt(biomeNames.size());
            for (String s : biomeNames) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                buf.putShort((short)b.length);
                buf.put(b);
            }
            buf.putInt(fullStrings.size());
            for (String s : fullStrings) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                buf.putShort((short)b.length);
                buf.put(b);
            }
            sec.wire = Arrays.copyOf(buf.array(), buf.position());
            return sec;
        } catch (Throwable t) {
            java.io.StringWriter sw = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(sw));
            System.err.println("[CrusstyGen] [frozen236] section capture failed sy=" + sy + ":\n" + sw);
            return null;
        }
    }

    /** decoSnapSection entry: cached bytes or fall back to live $orig path. */
    static volatile Method M_snapOrig;
    static volatile Method M_rangeOrig;
    static volatile Method M_hmOrig;
    static volatile Method M_runOrig;
    static volatile boolean origResolved;

    static void resolveOrig() throws Exception {
        if (origResolved) {
            return;
        }
        synchronized (CAP_LOCK) {
            if (origResolved) {
                return;
            }
            M_snapOrig = DecoDriver.class.getDeclaredMethod("decoSnapSection$orig", int.class, int.class, int.class);
            M_snapOrig.setAccessible(true);
            M_rangeOrig = DecoDriver.class.getDeclaredMethod("decoSnapSectionRange$orig", int.class, int.class, int.class, int.class);
            M_rangeOrig.setAccessible(true);
            M_hmOrig = DecoDriver.class.getDeclaredMethod("decoHeightmaps$orig", int.class, int.class);
            M_hmOrig.setAccessible(true);
            M_runOrig = DecoDriver.class.getDeclaredMethod("runChunk$orig", long.class, int.class, int.class,
                Class.forName("org.bukkit.generator.LimitedRegion"), Class.forName("com.planeta.crussty.DecoDriver$CachedDeco"));
            M_runOrig.setAccessible(true);
            origResolved = true;
        }
    }

    public static byte[] snapOrLive(Object driver, int cx, int cz, int sy) {
        byte[] r = snap(cx, cz, sy);
        if (r != null) {
            return r;
        }
        try {
            resolveOrig();
            return (byte[])M_snapOrig.invoke(driver, cx, cz, sy);
        } catch (Throwable t) {
            broken = true;
            LOG.warning("[frozen236] snap fallback failed: " + t);
            return null;
        }
    }

    public static byte[] snapRangeOrLive(Object driver, int cx, int cz, int sy0, int n) {
        byte[] r = snapRange(cx, cz, sy0, n);
        if (r != null) {
            return r;
        }
        try {
            resolveOrig();
            return (byte[])M_rangeOrig.invoke(driver, cx, cz, sy0, n);
        } catch (Throwable t) {
            broken = true;
            LOG.warning("[frozen236] snapRange fallback failed: " + t);
            return null;
        }
    }

    public static int[] hmOrLive(Object driver, int cx, int cz) {
        int[] r = hm(cx, cz);
        if (r != null) {
            return r;
        }
        try {
            resolveOrig();
            return (int[])M_hmOrig.invoke(driver, cx, cz);
        } catch (Throwable t) {
            broken = true;
            LOG.warning("[frozen236] hm fallback failed: " + t);
            return null;
        }
    }

    public static void runOrig(Object driver, long l, int cx, int cz, Object limited, Object cached) {
        try {
            resolveOrig();
            M_runOrig.invoke(driver, l, cx, cz, limited, cached);
        } catch (java.lang.reflect.InvocationTargetException it) {
            Throwable c = it.getCause() != null ? it.getCause() : it;
            if (c instanceof RuntimeException) {
                throw (RuntimeException)c;
            }
            if (c instanceof Error) {
                throw (Error)c;
            }
            throw new RuntimeException(c);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /** decoSnapSection head hook: null -> fall through to live path. */
    public static byte[] snap(int cx, int cz, int sy) {
        if (!captured || broken) {
            return null;
        }
        int[] cur = CURRENT.get();
        if (cur != null && cur[0] == cx && cur[1] == cz) {
            return null;
        }
        if (cx < minX || cx > maxX || cz < minZ || cz > maxZ) {
            return null;
        }
        HashMap<Integer, Sec> m = SECS.get(key(cx, cz));
        if (m == null) {
            return null;
        }
        Sec s = m.get(sy);
        return s == null ? null : s.wire;
    }

    /** decoSnapSectionRange head hook: serialized range of cached sections. */
    public static byte[] snapRange(int cx, int cz, int sy0, int n) {
        if (!captured || broken) {
            return null;
        }
        int[] cur = CURRENT.get();
        if (cur != null && cur[0] == cx && cur[1] == cz) {
            return null;
        }
        if (cx < minX || cx > maxX || cz < minZ || cz > maxZ) {
            return null;
        }
        HashMap<Integer, Sec> m = SECS.get(key(cx, cz));
        if (m == null) {
            return null;
        }
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(49152);
            java.io.DataOutputStream dos = new java.io.DataOutputStream(bos);
            java.nio.ByteBuffer lb = java.nio.ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < n; ++i) {
                Sec s = m.get(sy0 + i);
                if (s == null) {
                    dos.writeInt(0);
                    continue;
                }
                dos.writeInt(s.wire.length);
                dos.write(s.wire);
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /** decoHeightmaps head hook: cached 512-int height pair. */
    public static int[] hm(int cx, int cz) {
        if (!captured || broken) {
            return null;
        }
        int[] cur = CURRENT.get();
        if (cur != null && cur[0] == cx && cur[1] == cz) {
            return null;
        }
        if (cx < minX || cx > maxX || cz < minZ || cz > maxZ) {
            return null;
        }
        return HMS.get(key(cx, cz));
    }

    static BlockState frozenState(int cx, int cz, int x, int y, int z) {
        HashMap<Integer, Sec> m = SECS.get(key(cx, cz));
        if (m == null) {
            return null;
        }
        int sy = y >> 4;
        Sec s = m.get(sy);
        if (s == null || s.pal == null) {
            return null;
        }
        if (s.bits == 0 || s.raw.length == 0) {
            return s.pal[0];
        }
        int idx = ((y & 15) * 16 + (z & 15)) * 16 + (x & 15);
        int per = 64 / s.bits;
        long v = s.raw[idx / per];
        int sh = (idx % per) * s.bits;
        int pi = (int)((v >>> sh) & ((1 << s.bits) - 1));
        if (pi < 0 || pi >= s.pal.length) {
            return null;
        }
        return s.pal[pi];
    }

    /** Wraps the deco region so canSurvive reads the frozen view. */
    public static LevelReader wrapReader(WorldGenRegion reg) {
        if (!captured || broken) {
            return reg;
        }
        final WorldGenRegion freg = reg;
        return (LevelReader)Proxy.newProxyInstance(FrozenCache.class.getClassLoader(),
            new Class<?>[]{LevelReader.class},
            new java.lang.reflect.InvocationHandler() {
                @Override
                public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] a) throws Throwable {
                    String n = m.getName();
                    if (n.equals("getBlockState") && a != null && a.length == 1 && a[0] instanceof BlockPos) {
                        BlockPos p = (BlockPos)a[0];
                        int cx = p.getX() >> 4;
                        int cz = p.getZ() >> 4;
                        int[] cur = CURRENT.get();
                        if (cur != null && cur[0] == cx && cur[1] == cz) {
                            return freg.getBlockState(p);
                        }
                        BlockState st = frozenState(cx, cz, p.getX(), p.getY(), p.getZ());
                        if (st != null) {
                            return st;
                        }
                        return freg.getBlockState(p);
                    }
                    if (n.equals("getFluidState") && a != null && a.length == 1 && a[0] instanceof BlockPos) {
                        BlockPos p = (BlockPos)a[0];
                        int cx = p.getX() >> 4;
                        int cz = p.getZ() >> 4;
                        int[] cur = CURRENT.get();
                        if (cur != null && cur[0] == cx && cur[1] == cz) {
                            return freg.getFluidState(p);
                        }
                        BlockState st = frozenState(cx, cz, p.getX(), p.getY(), p.getZ());
                        if (st != null) {
                            return st.getFluidState();
                        }
                        return freg.getFluidState(p);
                    }
                    try {
                        return m.invoke(freg, a);
                    } catch (java.lang.reflect.InvocationTargetException it) {
                        throw it.getCause() != null ? it.getCause() : it;
                    }
                }
            });
    }

    static long lastServe;
    static long serveN;

    public static String statsLine() {
        return "[frozen236] on=" + ON + " captured=" + captured + " broken=" + broken
            + " secs=" + secCount + " chunks=" + SECS.size() + " hms=" + HMS.size();
    }
}
