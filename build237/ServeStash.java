package com.planeta.crussty;

import ca.spottedleaf.concurrentutil.completable.Completable;
import ca.spottedleaf.concurrentutil.executor.Cancellable;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionFileType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

/**
 * cont-237 serve-stash: stashes the last SAVED CompoundTag of a chunk (CHUNK_DATA channel)
 * and serves subsequent loads of the same chunk straight from memory, skipping the
 * disk read + zlib decompress + NBT parse of the region file.
 *
 * Correctness model (bit-exactness):
 *  - stash value = the exact tag handed to scheduleSave by ChunkMap.save (= what lands
 *    on disk, bit-equal content);
 *  - an unloaded chunk cannot mutate (no holder -> no ticks), so the stashed tag equals
 *    both the disk content and the content vanilla would have re-parsed;
 *  - a re-saved chunk (dirty after reload) overwrites the entry at scheduleSave;
 *  - a reload served from stash keeps the entry (LRU, refresh-on-save); the load path
 *    (upgradeChunkTag + SerializableChunkData.parse) treats the tag read-only;
 *  - POI and ENTITY channels are untouched (filter: RegionFileType.CHUNK_DATA only).
 *
 * Kill-switch: CRUS_SERVE_STASH=0 -> every hook no-ops (vanilla path verbatim).
 * Diag: CRUS_SERVE_STASH_DIAG=1 -> periodic put/hit lines.
 */
public final class ServeStash {
    private static final Logger LOG = Logger.getLogger("ServeStash");

    public static final boolean ON = !"0".equals(System.getenv("CRUS_SERVE_STASH"));
    private static final boolean DIAG = "1".equals(System.getenv("CRUS_SERVE_STASH_DIAG"));
    private static final int CAP = capFromEnv();
    private static final Cancellable NOOP_CANCEL = () -> false;

    private static final Map<ServerLevel, Map<Long, CompoundTag>> BY_LEVEL = new ConcurrentHashMap<>();
    static final AtomicLong PUT = new AtomicLong();
    static final AtomicLong HIT = new AtomicLong();
    static final AtomicLong MISS = new AtomicLong();

    static final class LRU extends LinkedHashMap<Long, CompoundTag> {
        LRU() { super(64, 0.75f, true); }
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CompoundTag> e) {
            return size() > CAP;
        }
    }

    private static int capFromEnv() {
        try {
            String s = System.getenv("CRUS_SERVE_STASH_CAP");
            if (s == null || s.trim().isEmpty()) return 1024;
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 1024;
        }
    }

    private static boolean isChunkType(Object type) {
        return type == RegionFileType.CHUNK_DATA;
    }

    private static Map<Long, CompoundTag> mapFor(ServerLevel level) {
        return BY_LEVEL.computeIfAbsent(level, k -> java.util.Collections.synchronizedMap(new LRU()));
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /** Hook target: MoonriseRegionFileIO.scheduleSave(ServerLevel,int,int,CompoundTag,RegionFileType,Priority). */
    public static void onSave(ServerLevel level, int x, int z, CompoundTag tag, RegionFileType type) {
        if (!ON || tag == null || !isChunkType(type)) return;
        mapFor(level).put(key(x, z), tag);
        long p = PUT.incrementAndGet();
        if (DIAG && p % 250 == 0) LOG.info("[serve-stash] put#" + p + " (" + x + "," + z + ")");
    }

    /** Hook target: MoonriseRegionFileIO.loadDataAsync(ServerLevel,int,int,RegionFileType,boolean,Priority). */
    public static Completable onLoadComp(ServerLevel level, int x, int z, RegionFileType type) {
        if (!ON || !isChunkType(type)) return null;
        CompoundTag t = GLOBAL.get(key(x, z));
        if (t == null) {
            Map<Long, CompoundTag> m = BY_LEVEL.get(level);
            t = m == null ? null : m.get(key(x, z));
        }
        if (t == null) { MISS.incrementAndGet(); return null; }
        long h = HIT.incrementAndGet();
        if (DIAG) LOG.info("[serve-stash] hit-comp#" + h + " (" + x + "," + z + ")");
        return Completable.completed(t);
    }

    /** Hook target: MoonriseRegionFileIO.loadDataAsync(ServerLevel,int,int,RegionFileType,BiConsumer,boolean). */
    public static Cancellable onLoadBi(ServerLevel level, int x, int z, RegionFileType type, BiConsumer<CompoundTag, Throwable> cb) {
        if (!ON || !isChunkType(type) || cb == null) return null;
        CompoundTag t = GLOBAL.get(key(x, z));
        if (t == null) {
            Map<Long, CompoundTag> m = BY_LEVEL.get(level);
            t = m == null ? null : m.get(key(x, z));
        }
        if (t == null) { MISS.incrementAndGet(); return null; }
        long h = HIT.incrementAndGet();
        if (DIAG) LOG.info("[serve-stash] hit-bi#" + h + " (" + x + "," + z + ")");
        cb.accept(t, null);
        return NOOP_CANCEL;
    }

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(ServeStash::dumpProbe, "serve-stash-dump"));
    }


    public static void probeJ(String site, long key) {
        java.util.concurrent.atomic.AtomicLong c = PROBE_HITS.computeIfAbsent(site, k -> new java.util.concurrent.atomic.AtomicLong());
        long v = c.incrementAndGet();
        LOG.info("[serve-probe] " + site + " #" + v + " key=" + key);
    }
    public static long chunkPosXY(net.minecraft.world.level.ChunkPos pos) {
        return pos == null ? -1L : key(pos.x(), pos.z());
    }


    /**
     * TAIL hook: SerializableChunkData.write() return value = the exact tag being
     * handed to region IO (both eager and lazy save paths build it here).
     * No level context exists on this path; the campaign protocol is single-dimension
     * (overworld rect 3000..3011) so a pos-only global key is safe there.
     */
    public static void onSerWrite(Object src, CompoundTag tag) {
        if (!ON || tag == null || !(src instanceof net.minecraft.world.level.chunk.storage.SerializableChunkData scd)) return;
        net.minecraft.world.level.ChunkPos pos = scd.chunkPos();
        if (pos == null) return;
        GLOBAL.put(key(pos.x(), pos.z()), tag);
        if (DIAG) LOG.info("[serve-stash] serWrite-in (" + pos.x() + "," + pos.z() + ")");
        long p = PUT.incrementAndGet();
        if (DIAG) LOG.info("[serve-stash] put#" + p + " (" + pos.x() + "," + pos.z() + ") status=" + getTagStatus(tag));
    }
    private static final Map<Long, CompoundTag> GLOBAL = java.util.Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, CompoundTag> e) { return size() > CAP; }
    });

    private static String getTagStatus(CompoundTag tag) {
        try {
            net.minecraft.nbt.Tag dv = tag.get("DataVersion");
            net.minecraft.nbt.Tag xp = tag.get("xPos");
            return "dv=" + (dv == null ? "?" : dv.toString()) + " xp=" + (xp == null ? "?" : xp.toString()) + " keys=" + tag.size();
        } catch (Throwable t) { return "ERR:" + t; }
    }


    /**
     * HEAD hook on the lazy scheduleSave overload (the chunk-unload save path):
     * subscribes to the tag-source Completable and stashes the exact tag the moment
     * the holder materializes it. Observer only - the save chain is untouched.
     */
    public static void onLazySave(ServerLevel level, int x, int z,
                                  ca.spottedleaf.concurrentutil.completable.Completable<CompoundTag> src, RegionFileType type) {
        if (!ON || src == null || !isChunkType(type)) return;
        final int fx = x, fz = z;
        try {
            src.thenAccept((CompoundTag tag) -> {
                if (tag == null) return;
                mapFor(level).put(key(fx, fz), tag);
                GLOBAL.put(key(fx, fz), tag);
                long p = PUT.incrementAndGet();
                if (DIAG) LOG.info("[serve-stash] put#" + p + " (" + fx + "," + fz + ")");
            });
        } catch (Throwable t) {
            LOG.warning("[serve-stash] lazy subscribe failed: " + t);
        }
    }

    private ServeStash() {}
    // ===== save-path probe (cont-237 phase 0) =====
    private static final java.util.concurrent.atomic.AtomicLong PROBE = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.Map<String, java.util.concurrent.atomic.AtomicLong> PROBE_HITS = new java.util.concurrent.ConcurrentHashMap<>();
    public static void probe(String site, int x, int z) {
        java.util.concurrent.atomic.AtomicLong c = PROBE_HITS.computeIfAbsent(site, k -> new java.util.concurrent.atomic.AtomicLong());
        long v = c.incrementAndGet();
        if (v <= 40L || v % 500L == 0) LOG.info("[serve-probe] " + site + " #" + v + " (" + x + "," + z + ")");
    }
    public static void probePlain(String site) {
        java.util.concurrent.atomic.AtomicLong c = PROBE_HITS.computeIfAbsent(site, k -> new java.util.concurrent.atomic.AtomicLong());
        long v = c.incrementAndGet();
        if (v <= 40L || v % 500L == 0) LOG.info("[serve-probe] " + site + " #" + v);
    }
    public static void dumpProbe() {
        LOG.info("[serve-probe] FINAL put=" + PUT + " hit=" + HIT + " miss=" + MISS + " sites=" + PROBE_HITS);
    }

}
