/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.ReportedException
 *  net.minecraft.core.BlockPos
 *  net.minecraft.core.Direction
 *  net.minecraft.core.Direction$Axis
 *  net.minecraft.core.Holder
 *  net.minecraft.core.Holder$Reference
 *  net.minecraft.core.Registry
 *  net.minecraft.core.SectionPos
 *  net.minecraft.core.registries.BuiltInRegistries
 *  net.minecraft.core.registries.Registries
 *  net.minecraft.resources.Identifier
 *  net.minecraft.resources.ResourceKey
 *  net.minecraft.server.level.WorldGenRegion
 *  net.minecraft.tags.BlockTags
 *  net.minecraft.tags.TagKey
 *  net.minecraft.util.BitStorage
 *  net.minecraft.util.RandomSource
 *  net.minecraft.util.StaticCache2D
 *  net.minecraft.world.RandomizableContainer
 *  net.minecraft.world.entity.EntityType
 *  net.minecraft.world.entity.EntityTypes
 *  net.minecraft.world.level.BlockGetter
 *  net.minecraft.world.level.ChunkPos
 *  net.minecraft.world.level.EmptyBlockGetter
 *  net.minecraft.world.level.LevelReader
 *  net.minecraft.world.level.StructureManager
 *  net.minecraft.world.level.WorldGenLevel
 *  net.minecraft.world.level.biome.Biome
 *  net.minecraft.world.level.biome.Biome$TemperatureModifier
 *  net.minecraft.world.level.biome.BiomeManager
 *  net.minecraft.world.level.block.Block
 *  net.minecraft.world.level.block.Blocks
 *  net.minecraft.world.level.block.RotatedPillarBlock
 *  net.minecraft.world.level.block.entity.BlockEntity
 *  net.minecraft.world.level.block.entity.SpawnerBlockEntity
 *  net.minecraft.world.level.block.state.BlockState
 *  net.minecraft.world.level.block.state.properties.BlockStateProperties
 *  net.minecraft.world.level.block.state.properties.Property
 *  net.minecraft.world.level.chunk.ChunkAccess
 *  net.minecraft.world.level.chunk.ChunkGenerator
 *  net.minecraft.world.level.chunk.LevelChunkSection
 *  net.minecraft.world.level.chunk.Palette
 *  net.minecraft.world.level.chunk.PalettedContainer
 *  net.minecraft.world.level.chunk.PalettedContainer$Data
 *  net.minecraft.world.level.chunk.status.ChunkDependencies
 *  net.minecraft.world.level.chunk.status.ChunkStatus
 *  net.minecraft.world.level.chunk.status.ChunkStep
 *  net.minecraft.world.level.levelgen.GenerationStep$Decoration
 *  net.minecraft.world.level.levelgen.Heightmap
 *  net.minecraft.world.level.levelgen.Heightmap$Types
 *  net.minecraft.world.level.levelgen.RandomSupport
 *  net.minecraft.world.level.levelgen.WorldgenRandom
 *  net.minecraft.world.level.levelgen.XoroshiroRandomSource
 *  net.minecraft.world.level.levelgen.placement.FeaturePlacer
 *  net.minecraft.world.level.levelgen.placement.PlacedFeature
 *  net.minecraft.world.level.levelgen.structure.BoundingBox
 *  net.minecraft.world.level.levelgen.structure.Structure
 *  net.minecraft.world.level.levelgen.structure.StructurePiece
 *  net.minecraft.world.level.levelgen.structure.StructureStart
 *  net.minecraft.world.level.material.Fluid
 *  net.minecraft.world.level.material.Fluids
 *  net.minecraft.world.level.storage.loot.BuiltInLootTables
 *  org.bukkit.World
 *  org.bukkit.craftbukkit.generator.CraftLimitedRegion
 *  org.bukkit.generator.BlockPopulator
 *  org.bukkit.generator.LimitedRegion
 *  org.bukkit.generator.WorldInfo
 */
package com.planeta.crussty;

import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.CoverStage;
import com.planeta.crussty.CrusstyChunkGenerator;
import com.planeta.crussty.DecoStats;
import com.planeta.crussty.GenStats;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.BitStorage;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkDependencies;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.bukkit.World;
import org.bukkit.craftbukkit.generator.CraftLimitedRegion;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;
import sun.misc.Unsafe;

public final class DecoDriver
extends BlockPopulator {
    private static volatile String[] STATES;
    private static volatile BlockState[] STATE_FAST;
    private static volatile String[][] PLAN;
    private static volatile Map<String, Set<String>> BIOME_FEATURES;
    private static volatile Set<String> POSSIBLE_BIOMES;
    private static final Map<String, BlockState> STATE_CACHE;
    private static volatile boolean ACTIVE;
    private static final Heightmap.Types[] TYPES;
    private static final Direction[] DIRS;
    private static final Direction.Axis[] AXES;
    private static final boolean SNAP_POOL_ON;
    private static final Logger LOG;
    private static final ThreadLocal<int[]> OPS_BUF;
    private static final ThreadLocal<int[]> DROP_BUF;
    private static final ThreadLocal<int[]> RUNS_BUF;
    private static final ThreadLocal<int[]> PER_RUN_BUF;
    private static final ThreadLocal<int[]> META_BUF;
    private static final boolean S1_SUBBATCH;
    private static volatile boolean S1_BATCH_BROKEN;
    private static final ConcurrentHashMap<String, Holder.Reference<PlacedFeature>> DELEGATE_HOLDER;
    private static final Set<String> DELEGATE_MISSING;
    private static volatile int CACHE_MODE;
    private static final ConcurrentHashMap<Long, CachedDeco> DECO_CACHE;
    private final World world;
    private final ThreadLocal<WorldGenRegion> REG = new ThreadLocal();
    private static volatile ChunkGenerator NMS_GEN;
    private static volatile DecoDriver ORE_BRIDGE;
    private static final int SKIP_RING;
    private static final boolean RECTPIN;
    private static volatile boolean FIRST_LOGGED;
    private static volatile boolean FLAGS_SENT;
    private static volatile Map<Integer, List<Structure>> STRUCT_BY_STEP;
    private static volatile int FF_MODE;
    private static volatile int FF_DEP_SIZE;
    private static volatile boolean FF_TRIED;
    private static volatile Field FF_F_STEP;
    private static volatile Field FF_F_CACHE;
    private static final int STRUCT_POOL_N;
    private static final ExecutorService STRUCT_POOL;
    private static volatile Map<Structure, String> STRUCT_NAMES;
    private final HashMap<Long, Set<String>> CHUNK_BIOMES = new HashMap();
    private final HashMap<Biome, String> BIOME_KEY_CACHE = new HashMap();
    private static final IdentityHashMap<Biome, Long> BIOME_CAPS;
    private static final boolean SURVIVE_HIST_ON;
    private static final Field F_STORAGE;
    private static final Field F_PALETTE;
    private static final Field F_BIOMES;
    private static final ConcurrentHashMap<BlockState, StateMeta> STATE_META;
    private static final ConcurrentHashMap<BlockState, String> STATE_FULL;
    private static final ThreadLocal<ByteBuffer> RANGE_BUF;
    private static final Unsafe U;
    private static final long L_BASE;
    private static final long B_BASE;
    private static final ThreadLocal<ByteBuffer> SNAP_BUF;
    static final int DECO_OFFLOAD;
    static final int DECO_Q;
    static final ConcurrentLinkedQueue<QJob> DECO_QUEUE;
    static volatile boolean Q_BROKEN;
    private static final BatchCpuClock BATCH_CPU;
    private static final Map<String, float[]> FREEZE_CLIMATES;

    private static int initFFMode() {
        String string = System.getenv("CRUS_STRUCT_FF");
        if (string == null || string.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Math.min(2, Integer.parseInt(string.trim())));
        }
        catch (Exception exception) {
            return 0;
        }
    }

    private static int initStructPool() {
        String string = System.getenv("CRUS_STRUCT_POOL");
        if (string == null || string.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Math.min(4, Integer.parseInt(string.trim())));
        }
        catch (Exception exception) {
            return 0;
        }
    }

    private static void ffInit() {
        if (FF_TRIED) {
            return;
        }
        FF_TRIED = true;
        try {
            FF_F_STEP = WorldGenRegion.class.getDeclaredField("generatingStep");
            FF_F_STEP.setAccessible(true);
        }
        catch (Throwable throwable) {
            FF_F_STEP = null;
        }
        try {
            FF_F_CACHE = WorldGenRegion.class.getDeclaredField("cache");
            FF_F_CACHE.setAccessible(true);
        }
        catch (Throwable throwable) {
            FF_F_CACHE = null;
        }
    }

    private static int[] ffClipCenter(StructureStart structureStart, BoundingBox boundingBox) {
        List list = structureStart.getPieces();
        if (list == null || list.isEmpty()) {
            return null;
        }
        Object object = null;
        for (StructurePiece structurePiece : list) {
            if (!structurePiece.getBoundingBox().intersects(boundingBox)) continue;
            object = structurePiece;
            break;
        }
        if (object == null) {
            return null;
        }
        if (!object.getClass().getName().startsWith("net.minecraft.world.level.levelgen.structure.structures.MineshaftPieces$")) {
            return null;
        }
        BoundingBox boundingBox2 = object.getBoundingBox();
        int n = Math.max(boundingBox2.minX() - 1, boundingBox.minX());
        int n2 = Math.min(boundingBox2.maxX() + 1, boundingBox.maxX());
        int n3 = Math.max(boundingBox2.minZ() - 1, boundingBox.minZ());
        int n4 = Math.min(boundingBox2.maxZ() + 1, boundingBox.maxZ());
        if (n2 < n || n4 < n3) {
            return null;
        }
        int n5 = (n + n2) / 2 - 2 >> 4;
        int n6 = (n3 + n4) / 2 - 2 >> 4;
        return new int[]{n5, n6};
    }

    private static boolean ffWouldThrowFirstQuery(StructureStart structureStart, BoundingBox boundingBox, int n, int n2, FfCtx ffCtx) {
        int n3;
        if (ffCtx == null) {
            return false;
        }
        int[] nArray = DecoDriver.ffClipCenter(structureStart, boundingBox);
        if (nArray == null) {
            return false;
        }
        int n4 = Math.abs(nArray[0] - n);
        int n5 = Math.max(n4, n3 = Math.abs(nArray[1] - n2));
        ChunkStatus chunkStatus = n5 < ffCtx.depSize() ? ffCtx.deps().get(n5) : null;
        return chunkStatus == null || !ChunkStatus.BIOMES.isOrBefore(chunkStatus);
    }

    private static int cacheModeEnv() {
        try {
            String string = System.getenv("CRUS_DECO_CACHE");
            return string == null ? 0 : Integer.parseInt(string.trim());
        }
        catch (Throwable throwable) {
            return 0;
        }
    }

    public static String cacheControl(String string) {
        if (string == null) {
            string = "stat";
        }
        String string2 = string.split(" ", 2)[0];
        String string3 = string.length() > string2.length() + 1 ? string.substring(string2.length() + 1) : null;
        switch (string2) {
            case "off": {
                CACHE_MODE = 0;
                break;
            }
            case "record": {
                CACHE_MODE = 1;
                break;
            }
            case "replay": {
                CACHE_MODE = 2;
                break;
            }
            case "flush": {
                DECO_CACHE.clear();
                break;
            }
            case "save": {
                if (string3 != null && !string3.isBlank()) {
                    return DecoDriver.cacheSave(string3);
                }
                return "save: path required";
            }
            case "load": {
                if (string3 != null && !string3.isBlank()) {
                    return DecoDriver.cacheLoad(string3);
                }
                return "load: path required";
            }
        }
        int n = DECO_CACHE.size();
        long l = 0L;
        for (CachedDeco cachedDeco : DECO_CACHE.values()) {
            l += (long)cachedDeco.opsTotal;
        }
        return "mode=" + CACHE_MODE + " chunks=" + n + " ops=" + l;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static String cacheSave(String string) {
        try (DataOutputStream dataOutputStream = new DataOutputStream(new GZIPOutputStream((OutputStream)new FileOutputStream(string), 65536));){
            ConcurrentHashMap<Long, CachedDeco> concurrentHashMap = DECO_CACHE;
            synchronized (concurrentHashMap) {
                dataOutputStream.writeInt(0x43444331);
                dataOutputStream.writeInt(DECO_CACHE.size());
                for (Map.Entry<Long, CachedDeco> entry : DECO_CACHE.entrySet()) {
                    dataOutputStream.writeLong(entry.getKey());
                    ArrayList<Object> arrayList = entry.getValue().timeline;
                    dataOutputStream.writeInt(arrayList.size());
                    for (Object object : arrayList) {
                        if (object instanceof int[]) {
                            int[] nArray = (int[])object;
                            dataOutputStream.writeByte(0);
                            dataOutputStream.writeInt(nArray.length / 6);
                            for (int n : nArray) {
                                dataOutputStream.writeInt(n);
                            }
                            continue;
                        }
                        if (!(object instanceof DelegRec)) continue;
                        DelegRec delegRec = (DelegRec)object;
                        dataOutputStream.writeByte(1);
                        dataOutputStream.writeUTF(delegRec.name);
                        dataOutputStream.writeInt(delegRec.step);
                        dataOutputStream.writeInt(delegRec.gid);
                    }
                }
            }
        }
        catch (Throwable throwable) {
            return "save FAILED: " + String.valueOf(throwable);
        }
        return "saved " + DECO_CACHE.size() + " chunks -> " + string;
    }

    public static String cacheLoad(String string) {
        ConcurrentHashMap<Long, CachedDeco> concurrentHashMap;
        block13: {
            concurrentHashMap = new ConcurrentHashMap<Long, CachedDeco>();
            try {
                String string2;
                try (DataInputStream dataInputStream = new DataInputStream(new GZIPInputStream((InputStream)new FileInputStream(string), 65536));){
                    if (dataInputStream.readInt() == 0x43444331) {
                        int n = dataInputStream.readInt();
                        for (int i = 0; i < n; ++i) {
                            long l = dataInputStream.readLong();
                            CachedDeco cachedDeco = new CachedDeco();
                            int n2 = dataInputStream.readInt();
                            for (int j = 0; j < n2; ++j) {
                                int n3;
                                int n4 = dataInputStream.readUnsignedByte();
                                if (n4 == 0) {
                                    int n5 = dataInputStream.readInt();
                                    int[] nArray = new int[n5 * 6];
                                    for (n3 = 0; n3 < nArray.length; ++n3) {
                                        nArray[n3] = dataInputStream.readInt();
                                    }
                                    cachedDeco.timeline.add(nArray);
                                    cachedDeco.opsTotal += n5;
                                    continue;
                                }
                                String string3 = dataInputStream.readUTF();
                                int n6 = dataInputStream.readInt();
                                n3 = dataInputStream.readInt();
                                cachedDeco.timeline.add(new DelegRec(string3, n6, n3));
                            }
                            concurrentHashMap.put(l, cachedDeco);
                        }
                        break block13;
                    }
                    string2 = "load FAILED: bad magic";
                }
                return string2;
            }
            catch (Throwable throwable) {
                return "load FAILED: " + String.valueOf(throwable);
            }
        }
        DECO_CACHE.clear();
        DECO_CACHE.putAll(concurrentHashMap);
        return "loaded " + concurrentHashMap.size() + " chunks <- " + string;
    }

    public static String bootInit() {
        String string = System.getenv("CRUS_DECO_CACHE_FILE");
        String string2 = System.getenv("CRUS_DECO_CACHE");
        String string3 = "boot: file=" + (string == null ? "none" : string) + " mode=" + (string2 == null ? "unset" : string2);
        if (string != null && !string.isBlank()) {
            try {
                File file = new File(string);
                string3 = file.exists() ? string3 + " | " + DecoDriver.cacheLoad(string) : string3 + " | file missing (fresh record boot)";
            }
            catch (Throwable throwable) {
                string3 = string3 + " | load error " + String.valueOf(throwable);
            }
        }
        return string3;
    }

    private WorldGenRegion reg() {
        return this.REG.get();
    }

    public void laneBind(Object object) {
        this.REG.set((WorldGenRegion)object);
    }

    public void laneUnbind() {
        this.REG.remove();
    }

    private void drainUntilDone(QJob qJob) {
        long l = 0L;
        while (!qJob.done.get()) {
            if (DECO_QUEUE.isEmpty() || !CrusstyChunkGenerator.decoAnyFree()) {
                long l2 = System.nanoTime();
                LockSupport.parkNanos(150000L);
                l += System.nanoTime() - l2;
                continue;
            }
            QJob qJob2 = DECO_QUEUE.poll();
            if (qJob2 == null) continue;
            this.executeJob(qJob2);
        }
        DecoStats.Q_WAIT_NS.addAndGet(l);
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private void executeJob(QJob qJob) {
        long l = DecoStats.Q_EXEC_N.incrementAndGet();
        if ((l & 0xFFL) == 0L) {
            LOG.info("[deco-q] exec=" + l + " q=" + DECO_QUEUE.size() + " waitMs=" + DecoStats.Q_WAIT_NS.get() / 1000000L);
        }
        ReentrantLock[] reentrantLockArray = new ReentrantLock[1];
        long l2 = System.nanoTime();
        long l3 = CrusstyChunkGenerator.decoAcquire(reentrantLockArray);
        DecoStats.ACQ_TOTAL.addAndGet(System.nanoTime() - l2);
        DecoStats.ACQ_CALLS.incrementAndGet();
        if (l3 == 0L) {
            qJob.done.set(true);
        } else {
            try {
                qJob.driver.REG.set(qJob.reg);
                long l4 = System.nanoTime();
                qJob.driver.runChunk(l3, qJob.cx, qJob.cz, qJob.lim, qJob.cache);
                DecoStats.recordChunk(System.nanoTime() - l4);
                if (qJob.cache != null) {
                    DECO_CACHE.put(DecoDriver.chunkKey(qJob.cx, qJob.cz), qJob.cache);
                }
            }
            catch (Throwable throwable) {
                LOG.warning("deco[q]: chunk " + qJob.cx + "," + qJob.cz + " failed: " + String.valueOf(throwable));
            }
            finally {
                qJob.driver.REG.remove();
                CrusstyChunkGenerator.decoRelease(reentrantLockArray);
                qJob.done.set(true);
            }
        }
    }

    private DecoDriver(World world) {
        this.world = world;
    }

    public static void setup(World world, String[] stringArray, String[][] stringArray2, Map<String, Set<String>> map, Set<String> set, Object object) {
        ChunkGenerator chunkGenerator;
        STATES = stringArray;
        BlockState[] blockStateArray = new BlockState[stringArray.length];
        for (int i = 0; i < stringArray.length; ++i) {
            blockStateArray[i] = DecoDriver.state(stringArray[i]);
        }
        STATE_FAST = blockStateArray;
        PLAN = stringArray2;
        BIOME_FEATURES = map;
        POSSIBLE_BIOMES = set;
        NMS_GEN = object instanceof ChunkGenerator ? (chunkGenerator = (ChunkGenerator)object) : null;
        world.getPopulators().add(new DecoDriver(world));
        ACTIVE = true;
    }

    public static boolean active() {
        return ACTIVE;
    }

    public static synchronized void setupOreTables(World world, String[] stringArray) {
        STATES = stringArray;
        BlockState[] blockStateArray = new BlockState[stringArray.length];
        for (int i = 0; i < stringArray.length; ++i) {
            blockStateArray[i] = DecoDriver.state(stringArray[i]);
        }
        STATE_FAST = blockStateArray;
        ORE_BRIDGE = new DecoDriver(world);
    }

    static String stateAt(int n) {
        String[] stringArray = STATES;
        return stringArray != null && n >= 0 && n < stringArray.length ? stringArray[n] : "idx" + n;
    }

    static DecoDriver oreBridge() {
        return ORE_BRIDGE;
    }

    void hookRegion(WorldGenRegion worldGenRegion) {
        if (worldGenRegion == null) {
            this.REG.remove();
        } else {
            this.REG.set(worldGenRegion);
        }
    }

    private static int skipRing() {
        try {
            return Integer.parseInt(Objects.requireNonNullElse(System.getenv("CRUS_DECO_SKIP_RING"), "2").trim());
        }
        catch (Throwable throwable) {
            return 2;
        }
    }

    private static boolean decoSkippable(int n, int n2) {
        if (SKIP_RING <= 0) {
            return false;
        }
        if (RECTPIN && GenStats.windowRect() == null) {
            int[] nArray = CoverStage.stagedRect();
            if (nArray != null) {
                return DecoDriver.skipRingDecision(nArray, n, n2);
            }
            return false;
        }
        int[] nArray = GenStats.windowRect();
        if (nArray == null) {
            return false;
        }
        return DecoDriver.skipRingDecision(nArray, n, n2);
    }

    private static boolean skipRingDecision(int[] nArray, int n, int n2) {
        int n3 = n < nArray[0] ? nArray[0] - n : Math.max(0, n - (nArray[0] + nArray[2]));
        int n4 = n2 < nArray[1] ? nArray[1] - n2 : Math.max(0, n2 - (nArray[1] + nArray[2]));
        return Math.max(n3, n4) >= SKIP_RING;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public void populate(WorldInfo worldInfo, Random random, int n, int n2, LimitedRegion limitedRegion) {
        if (ACTIVE && STATES != null && PLAN != null) {
            if (DecoStats.POP_DIAG) {
                boolean bl = GenStats.windowRect() != null;
                boolean bl2 = DecoDriver.decoSkippable(n, n2);
                if (bl) {
                    DecoStats.POP_POSTARM_N.incrementAndGet();
                } else {
                    DecoStats.POP_PREARM_N.incrementAndGet();
                }
                if (bl2) {
                    if (bl) {
                        DecoStats.POP_SKIP_POSTARM_N.incrementAndGet();
                    } else {
                        DecoStats.POP_SKIP_PREARM_N.incrementAndGet();
                    }
                }
                DecoStats.diagLine("pop " + n + " " + n2 + " armed=" + bl + " skip=" + bl2);
            }
            if (DecoDriver.decoSkippable(n, n2)) {
                DecoStats.SKIP_COUNT.incrementAndGet();
            } else {
                WorldGenRegion worldGenRegion;
                try {
                    worldGenRegion = (WorldGenRegion)((CraftLimitedRegion)limitedRegion).getHandle();
                }
                catch (Throwable throwable) {
                    ACTIVE = false;
                    LOG.warning("deco: region unwrap failed, native deco disabled: " + String.valueOf(throwable));
                    return;
                }
                if (CACHE_MODE == 2) {
                    CachedDeco cachedDeco = DECO_CACHE.get(DecoDriver.chunkKey(n, n2));
                    if (cachedDeco != null) {
                        this.REG.set(worldGenRegion);
                        try {
                            long l = System.nanoTime();
                            this.replayDeco(cachedDeco, n, n2);
                            DecoStats.recordChunk(System.nanoTime() - l);
                            DecoStats.REPLAY_COUNT.incrementAndGet();
                        }
                        catch (Throwable throwable) {
                            LOG.warning("deco: replay chunk " + n + "," + n2 + " failed: " + String.valueOf(throwable));
                        }
                        finally {
                            this.REG.remove();
                        }
                        return;
                    }
                    DecoStats.REPLAY_MISS.incrementAndGet();
                }
                this.REG.set(worldGenRegion);
                if (DECO_Q > 0 && !Q_BROKEN) {
                    try {
                        QJob qJob = new QJob(this, worldGenRegion, limitedRegion, n, n2, CACHE_MODE == 1 ? new CachedDeco() : null);
                        DECO_QUEUE.add(qJob);
                        this.drainUntilDone(qJob);
                    }
                    catch (Throwable throwable) {
                        Q_BROKEN = true;
                        LOG.warning("deco[q]: queue lane failed once, disabled for session: " + String.valueOf(throwable));
                    }
                    finally {
                        this.REG.remove();
                    }
                    return;
                }
                ReentrantLock[] reentrantLockArray = new ReentrantLock[1];
                long l = System.nanoTime();
                long l2 = CrusstyChunkGenerator.decoAcquire(reentrantLockArray);
                DecoStats.ACQ_TOTAL.addAndGet(System.nanoTime() - l);
                DecoStats.ACQ_CALLS.incrementAndGet();
                if (l2 != 0L) {
                    try {
                        long l3 = System.nanoTime();
                        CachedDeco cachedDeco = CACHE_MODE == 1 ? new CachedDeco() : null;
                        this.runChunk(l2, n, n2, limitedRegion, cachedDeco);
                        DecoStats.recordChunk(System.nanoTime() - l3);
                        if (cachedDeco != null) {
                            DECO_CACHE.put(DecoDriver.chunkKey(n, n2), cachedDeco);
                        }
                    }
                    catch (Throwable throwable) {
                        LOG.warning("deco: chunk " + n + "," + n2 + " failed: " + String.valueOf(throwable));
                    }
                    finally {
                        CrusstyChunkGenerator.decoRelease(reentrantLockArray);
                        this.REG.remove();
                    }
                }
            }
        }
    }

    private void replayDeco(CachedDeco cachedDeco, int n, int n2) {
        int n3 = n << 4;
        int n4 = n2 << 4;
        int n5 = this.reg().getMinY();
        long l = ChunkGenNative.decoDecoSeed(this.world.getSeed(), n3, n4);
        long l2 = System.nanoTime();
        int n6 = 0;
        ArrayList<Object> arrayList = cachedDeco.timeline;
        int n7 = arrayList.size();
        for (int i = 0; i < n7; ++i) {
            Object object = arrayList.get(i);
            if (!(object instanceof int[])) {
                if (!(object instanceof DelegRec)) continue;
                DelegRec delegRec = (DelegRec)object;
                this.delegateVanilla(delegRec.name, delegRec.step, delegRec.gid, l, n3, n5, n4);
                continue;
            }
            int[] nArray = (int[])object;
            int n8 = nArray.length / 6;
            for (int j = 0; j < n8; ++j) {
                DecoDriver.applyOpStatic(this.reg(), n3, n4, nArray, j * 6);
            }
            n6 += n8;
        }
        DecoStats.REPLAY_APPLY.addAndGet(System.nanoTime() - l2);
        DecoStats.REPLAY_OPS.addAndGet(n6);
    }

    private static void recordSeg(CachedDeco cachedDeco, int[] nArray, int n, int n2) {
        if (cachedDeco != null && n2 > 0) {
            int[] nArray2 = Arrays.copyOfRange(nArray, n, n + n2 * 6);
            cachedDeco.timeline.add(nArray2);
            cachedDeco.opsTotal += n2;
        }
    }

    private static void recordDeleg(CachedDeco cachedDeco, String string, int n, int n2) {
        if (cachedDeco != null) {
            cachedDeco.timeline.add(new DelegRec(string, n, n2));
        }
    }

    private static void sendStateFlags(long l) {
        try {
            byte[] byArray = new byte[STATES.length];
            for (int i = 0; i < STATES.length; ++i) {
                BlockState blockState = DecoDriver.state(STATES[i]);
                if (blockState == null) continue;
                byArray[i] = (byte)((blockState.isAir() ? 1 : 0) | (blockState.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) ? 2 : 0) | (blockState.isCollisionShapeFullBlock((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO) ? 4 : 0));
            }
            ChunkGenNative.decoSetFlags(l, byArray);
        }
        catch (Throwable throwable) {
            LOG.warning("deco: state-flags handshake failed (WG hm update-on-write off): " + String.valueOf(throwable));
        }
    }

    private void runChunk(long l, int n, int n2, LimitedRegion limitedRegion, CachedDeco cachedDeco) {
        int n3;
        Object[] objectArray;
        Object object;
        long l2;
        if (!FLAGS_SENT) {
            FLAGS_SENT = true;
            DecoDriver.sendStateFlags(l);
        }
        boolean bl = !FIRST_LOGGED;
        FIRST_LOGGED = true;
        int n4 = n << 4;
        int n5 = n2 << 4;
        int n6 = this.reg().getMinY();
        int n7 = this.reg().getMaxY();
        long l3 = this.world.getSeed();
        long l4 = ChunkGenNative.decoDecoSeed(l3, n4, n5);
        try {
            l2 = BiomeManager.obfuscateSeed((long)l3);
        }
        catch (Throwable throwable) {
            l2 = 0L;
        }
        ChunkGenNative.decoChunkBegin(l, n, n2, this.reg().getMinSectionY(), l2);
        DecoStats.diagLine("run " + n + " " + n2);
        Future<Object> future = null;
        if (STRUCT_POOL_N > 0) {
            WorldGenRegion worldGenRegion = this.reg();
            long l5 = l4;
            int n8 = n;
            int n9 = n2;
            future = STRUCT_POOL.submit(() -> {
                this.runStructuresIn(worldGenRegion, l5, n8, n9);
                return null;
            });
        }
        long l6 = System.nanoTime();
        long l7 = System.nanoTime();
        String[] stringArray = this.regionBiomes(n, n2);
        DecoStats.PLAN_BIOMES.addAndGet(System.nanoTime() - l7);
        int n10 = this.PLAN_TOTAL() * 2 + 16;
        int[] nArray = RUNS_BUF.get();
        if (nArray == null || nArray.length < n10) {
            nArray = new int[Math.max(n10, nArray == null ? 0 : nArray.length * 2)];
            RUNS_BUF.set(nArray);
        }
        int n11 = ChunkGenNative.decoChunkPlan(l, stringArray, nArray);
        n11 = DecoDriver.compactMissingRuns(nArray, n11);
        DecoStats.PLAN_TOTAL.addAndGet(System.nanoTime() - l6);
        if (bl) {
            object = new StringBuilder();
            objectArray = stringArray;
            n3 = objectArray.length;
            for (int i = 0; i < n3; ++i) {
                String string = objectArray[i];
                ((StringBuilder)object).append(string).append(' ');
            }
            LOG.info("[deco-dbg] biomes(" + stringArray.length + ")=" + String.valueOf(object) + " runs=" + n11);
        }
        if ((object = (Object)OPS_BUF.get()) == null) {
            object = new int[393216];
            OPS_BUF.set((int[])object);
        }
        if ((objectArray = (Object[])DROP_BUF.get()) == null) {
            objectArray = new int[3072];
            DROP_BUF.set((int[])objectArray);
        }
        n3 = 0;
        long l8 = System.nanoTime();
        if (future != null) {
            try {
                future.get();
            }
            catch (ExecutionException executionException) {
                Throwable throwable = executionException.getCause();
                if (throwable instanceof RuntimeException) {
                    RuntimeException runtimeException = (RuntimeException)throwable;
                    throw runtimeException;
                }
                if (throwable instanceof Error) {
                    Error error = (Error)throwable;
                    throw error;
                }
                throw new RuntimeException(throwable);
            }
            catch (InterruptedException interruptedException) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(interruptedException);
            }
        } else {
            this.runStructures(l4, n, n2);
        }
        DecoStats.STRUCT_TOTAL.addAndGet(System.nanoTime() - l8);
        n3 = S1_SUBBATCH && !S1_BATCH_BROKEN ? this.runChunkBatched(l, l4, n4, n6, n5, n7, nArray, n11, (int[])object, (int[])objectArray, bl, cachedDeco) : this.runPerFeature(l, l4, n4, n6, n5, n7, nArray, n11, 0, (int[])object, (int[])objectArray, bl, cachedDeco);
        DecoStats.OPS_TOTAL.addAndGet(n3);
        if (bl) {
            LOG.info("[deco-dbg] totalOps=" + n3);
        }
    }

    private int runPerFeature(long l, long l2, int n, int n2, int n3, int n4, int[] nArray, int n5, int n6, int[] nArray2, int[] nArray3, boolean bl, CachedDeco cachedDeco) {
        int n7 = 0;
        long l3 = 0L;
        long l4 = 0L;
        for (int i = n6; i < n5; ++i) {
            long l5;
            int n8 = nArray[i * 2];
            int n9 = nArray[i * 2 + 1];
            if (n8 < 0) break;
            DecoStats.FEATURES_TOTAL.incrementAndGet();
            long l6 = System.nanoTime();
            int n10 = ChunkGenNative.decoRunFeature(l, l2, -1L, n, n2, n3, n4, n8, n9, (Object)this, nArray2);
            long l7 = System.nanoTime() - l6;
            l3 += l7;
            DecoStats.RUN_BY_NAME.merge(PLAN[n8][n9], new long[]{l7, 1L}, (lArray, lArray2) -> {
                lArray[0] = lArray[0] + lArray2[0];
                lArray[1] = lArray[1] + lArray2[1];
                return lArray;
            });
            if (n10 == -2) {
                l5 = System.nanoTime();
                DecoDriver.recordDeleg(cachedDeco, PLAN[n8][n9], n8, n9);
                this.delegateVanilla(PLAN[n8][n9], n8, n9, l2, n, n2, n3);
                ChunkGenNative.decoDelegateMark(l);
                DecoStats.DELEGATE_TOTAL.addAndGet(System.nanoTime() - l5);
                DecoStats.DELEGATE_COUNT.incrementAndGet();
                DecoStats.DELEGATE_NAMES.merge(PLAN[n8][n9], 1L, Long::sum);
                continue;
            }
            if (bl && (n10 < 0 || i == 0)) {
                LOG.info("[deco-dbg] run k=" + i + " step=" + n8 + " gid=" + n9 + " -> n=" + n10);
            }
            if (n10 > 0) {
                n7 += n10;
                DecoDriver.recordSeg(cachedDeco, nArray2, 0, n10);
            }
            l5 = System.nanoTime();
            int n11 = 0;
            for (int j = 0; j < n10; ++j) {
                if (DecoDriver.applyOpStatic(this.reg(), n, n3, nArray2, j * 6)) continue;
                if (n11 * 3 + 2 >= nArray3.length) {
                    nArray3 = Arrays.copyOf(nArray3, nArray3.length * 2);
                }
                nArray3[n11 * 3] = nArray2[j * 6];
                nArray3[n11 * 3 + 1] = nArray2[j * 6 + 1];
                nArray3[n11 * 3 + 2] = nArray2[j * 6 + 2];
                ++n11;
            }
            if (n11 > 0) {
                ChunkGenNative.decoOpsDropped(l, nArray3, n11);
            }
            l4 += System.nanoTime() - l5;
        }
        DecoStats.RUN_TOTAL.addAndGet(l3);
        DecoStats.APPLY_TOTAL.addAndGet(l4);
        return n7;
    }

    private static int compactMissingRuns(int[] nArray, int n) {
        Set<String> set = DELEGATE_MISSING;
        if (set.isEmpty() || n <= 0) {
            return n;
        }
        String[][] stringArray = PLAN;
        if (stringArray == null) {
            return n;
        }
        int n2 = 0;
        for (int i = 0; i < n; ++i) {
            String string;
            int n3 = nArray[i * 2];
            int n4 = nArray[i * 2 + 1];
            String string2 = string = n3 >= 0 && n3 < stringArray.length && n4 >= 0 && n4 < stringArray[n3].length ? stringArray[n3][n4] : null;
            if (string != null && set.contains(string)) continue;
            if (n2 != i) {
                nArray[n2 * 2] = n3;
                nArray[n2 * 2 + 1] = n4;
            }
            ++n2;
        }
        return n2;
    }

    private int runChunkBatched(long l, long l2, int n2, int n3, int n4, int n5, int[] nArray, int n6, int[] nArray2, int[] nArray3, boolean bl, CachedDeco cachedDeco) {
        int[] nArray4;
        int n7 = 0;
        long l3 = 0L;
        long l4 = 0L;
        int[] nArray5 = PER_RUN_BUF.get();
        if (nArray5 == null || nArray5.length < n6 * 2) {
            nArray5 = new int[Math.max(n6 * 2, 128)];
            PER_RUN_BUF.set(nArray5);
        }
        if ((nArray4 = META_BUF.get()) == null) {
            nArray4 = new int[3];
            META_BUF.set(nArray4);
        }
        int n8 = 0;
        while (n8 < n6) {
            int n9;
            long l5 = System.nanoTime();
            long l6 = BATCH_CPU.getBean().getThreadCpuTime(Thread.currentThread().getId());
            try {
                n9 = DECO_OFFLOAD > 0 ? ChunkGenNative.decoRunBatchOffload(l, l2, -1L, n2, n3, n4, n5, nArray, n6, n8, (Object)this, nArray2, nArray5, nArray4, this.reg()) : ChunkGenNative.decoRunBatch(l, l2, -1L, n2, n3, n4, n5, nArray, n6, n8, (Object)this, nArray2, nArray5, nArray4);
            }
            catch (Throwable throwable) {
                S1_BATCH_BROKEN = true;
                LOG.warning("deco: decoRunBatch unavailable, S1 lane off for this session: " + String.valueOf(throwable));
                break;
            }
            long l7 = System.nanoTime() - l5;
            long l8 = BATCH_CPU.getBean().getThreadCpuTime(Thread.currentThread().getId()) - l6;
            int n10 = nArray4[0];
            int n11 = nArray4[1];
            int n12 = nArray4[2];
            if (n9 != -1 && n10 >= 0 && n10 <= n6 - n8 && n12 >= 0) {
                int n13;
                int n14;
                if (SNAP_POOL_ON) {
                    ChunkGenNative.decoSnapTakeTouched(l);
                }
                l3 += l7;
                DecoStats.S1_BATCHES.incrementAndGet();
                DecoStats.S1_BATCH_RUNS.addAndGet(n10);
                long[] lArray3 = DecoStats.BATCH_BY_KIND.computeIfAbsent(n11, n -> new long[4]);
                lArray3[0] = lArray3[0] + l7;
                lArray3[1] = lArray3[1] + 1L;
                lArray3[2] = lArray3[2] + (long)n10;
                lArray3[3] = lArray3[3] + l8;
                long l9 = System.nanoTime();
                int n15 = 0;
                boolean bl2 = n10 == 0 && n12 > 0;
                int n16 = bl2 ? 1 : n10;
                int n17 = 0;
                int n18 = 0;
                int n19 = 0;
                int n20 = 0;
                int n21 = 0;
                long l10 = 0L;
                long l11 = 0L;
                long l12 = 0L;
                WorldGenRegion worldGenRegion = this.reg();
                for (int i = 0; i < n16; ++i) {
                    int n22 = n8 + i;
                    n14 = nArray[n22 * 2];
                    n13 = nArray[n22 * 2 + 1];
                    int n23 = bl2 ? n12 : nArray5[i * 2];
                    long l13 = bl2 ? l7 / (long)Math.max(n16, 1) : (long)nArray5[i * 2 + 1] * 1000L;
                    DecoStats.FEATURES_TOTAL.incrementAndGet();
                    DecoStats.RUN_BY_NAME.merge(PLAN[n14][n13], new long[]{l13, 1L}, (lArray, lArray2) -> {
                        lArray[0] = lArray[0] + lArray2[0];
                        lArray[1] = lArray[1] + lArray2[1];
                        return lArray;
                    });
                    if (bl && n22 == 0) {
                        LOG.info("[deco-dbg] batch run 0 step=" + n14 + " gid=" + n13 + " -> n=" + n23 + " (S1 lane)");
                    }
                    int n24 = 0;
                    int n25 = Integer.MIN_VALUE;
                    int n26 = Integer.MIN_VALUE;
                    ChunkAccess chunkAccess = null;
                    int n27 = Integer.MIN_VALUE;
                    LevelChunkSection levelChunkSection = null;
                    int[] nArray6 = new int[16];
                    int[] nArray7 = new int[16];
                    int[] nArray8 = new int[16];
                    BlockState[] blockStateArray = new BlockState[16];
                    for (int j = 0; j < n23; ++j) {
                        long l14;
                        int n28 = (n15 + j) * 6;
                        int n29 = nArray2[n28 + 4];
                        if ((n29 & 0x20) == 0 && (n29 & 0x10) != 0) {
                            long l15;
                            int n30;
                            int n31;
                            int n32 = nArray2[n28 + 3];
                            BlockState blockState = null;
                            if (n32 >= 0 && n32 < STATES.length) {
                                BlockState[] blockStateArray2 = STATE_FAST;
                                BlockState blockState2 = blockState = blockStateArray2 != null && n32 < blockStateArray2.length ? blockStateArray2[n32] : DecoDriver.state(STATES[n32]);
                                if (blockState == null) {
                                    l14 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                                    n31 = DecoDriver.applyOpStatic(worldGenRegion, n2, n4, nArray2, n28);
                                    if (DecoStats.APPLY_PROF) {
                                        l11 += System.nanoTime() - l14;
                                    }
                                    ++n19;
                                    if (n31 != 0) continue;
                                    if (n24 * 3 + 2 >= nArray3.length) {
                                        nArray3 = Arrays.copyOf(nArray3, nArray3.length * 2);
                                    }
                                    nArray3[n24 * 3] = nArray2[n28];
                                    nArray3[n24 * 3 + 1] = nArray2[n28 + 1];
                                    nArray3[n24 * 3 + 2] = nArray2[n28 + 2];
                                    ++n24;
                                    ++n21;
                                    continue;
                                }
                            } else {
                                long l16 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                                boolean bl3 = DecoDriver.applyOpStatic(worldGenRegion, n2, n4, nArray2, n28);
                                if (DecoStats.APPLY_PROF) {
                                    l11 += System.nanoTime() - l16;
                                }
                                ++n19;
                                if (bl3) continue;
                                if (n24 * 3 + 2 >= nArray3.length) {
                                    nArray3 = Arrays.copyOf(nArray3, nArray3.length * 2);
                                }
                                nArray3[n24 * 3] = nArray2[n28];
                                nArray3[n24 * 3 + 1] = nArray2[n28 + 1];
                                nArray3[n24 * 3 + 2] = nArray2[n28 + 2];
                                ++n24;
                                ++n21;
                                continue;
                            }
                            int n33 = nArray2[n28 + 5];
                            int n34 = n32 * 31 + n29 * 7 + n33 & 0xF;
                            BlockState blockState3 = blockStateArray[n34];
                            if (blockState3 == null || nArray6[n34] != n32 + 1 || nArray7[n34] != n29 || nArray8[n34] != n33) {
                                blockState3 = blockState;
                                if ((n29 & 2) != 0) {
                                    try {
                                        n31 = n29 >> 2 & 3;
                                        blockState3 = (BlockState)blockState3.trySetValue((Property)RotatedPillarBlock.AXIS, (Comparable)AXES[n31]);
                                    }
                                    catch (Throwable throwable) {
                                        // empty catch block
                                    }
                                }
                                if ((n29 & 2) == 0 && (n29 & 0xC0) == 0 && n33 != 0) {
                                    try {
                                        int n35 = n33 & 0xF;
                                        if (n35 >= 1 && n35 <= 7) {
                                            blockState3 = (BlockState)blockState3.trySetValue((Property)BlockStateProperties.DISTANCE, (Comparable)Integer.valueOf(n35));
                                        }
                                        if ((n33 & 0x10) != 0) {
                                            blockState3 = (BlockState)blockState3.trySetValue((Property)BlockStateProperties.WATERLOGGED, (Comparable)Boolean.TRUE);
                                        }
                                    }
                                    catch (Throwable throwable) {
                                        // empty catch block
                                    }
                                }
                                nArray6[n34] = n32 + 1;
                                nArray7[n34] = n29;
                                nArray8[n34] = n33;
                                blockStateArray[n34] = blockState3;
                            }
                            n31 = n2 + nArray2[n28];
                            int n36 = nArray2[n28 + 1];
                            int n37 = n4 + nArray2[n28 + 2];
                            int n38 = n31 >> 4;
                            int n39 = n37 >> 4;
                            if (n38 != n25 || n39 != n26) {
                                chunkAccess = worldGenRegion.getChunk(n38, n39);
                                n25 = n38;
                                n26 = n39;
                                n27 = Integer.MIN_VALUE;
                            }
                            if ((n30 = worldGenRegion.getSectionIndex(n36)) < 0 || n30 >= chunkAccess.getSectionsCount()) {
                                ++n18;
                                ++n21;
                                if (n24 * 3 + 2 >= nArray3.length) {
                                    nArray3 = Arrays.copyOf(nArray3, nArray3.length * 2);
                                }
                                nArray3[n24 * 3] = nArray2[n28];
                                nArray3[n24 * 3 + 1] = nArray2[n28 + 1];
                                nArray3[n24 * 3 + 2] = nArray2[n28 + 2];
                                ++n24;
                                continue;
                            }
                            if (n30 != n27) {
                                levelChunkSection = chunkAccess.getSection(n30);
                                n27 = n30;
                            }
                            long l17 = l15 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                            if (!DecoStats.APPLY_SKIP) {
                                levelChunkSection.setBlockState(n31 & 0xF, n36 & 0xF, n37 & 0xF, blockState3, false);
                            }
                            if (DecoStats.APPLY_PROF) {
                                l10 += System.nanoTime() - l15;
                            }
                            ++n17;
                            continue;
                        }
                        long l18 = DecoStats.APPLY_PROF ? System.nanoTime() : 0L;
                        boolean bl4 = DecoDriver.applyOpStatic(worldGenRegion, n2, n4, nArray2, n28);
                        if (DecoStats.APPLY_PROF) {
                            l14 = System.nanoTime() - l18;
                            if ((n29 & 0x20) != 0) {
                                l12 += l14;
                            } else {
                                l11 += l14;
                            }
                        }
                        if ((n29 & 0x20) != 0) {
                            ++n20;
                        } else {
                            ++n19;
                        }
                        if (bl4) continue;
                        if (n24 * 3 + 2 >= nArray3.length) {
                            nArray3 = Arrays.copyOf(nArray3, nArray3.length * 2);
                        }
                        nArray3[n24 * 3] = nArray2[n28];
                        nArray3[n24 * 3 + 1] = nArray2[n28 + 1];
                        nArray3[n24 * 3 + 2] = nArray2[n28 + 2];
                        ++n24;
                        ++n21;
                    }
                    if (n24 > 0) {
                        ChunkGenNative.decoOpsDropped(l, nArray3, n24);
                    }
                    n15 += n23;
                }
                if (n17 != 0) {
                    DecoStats.AP_FAST_N.addAndGet(n17);
                }
                if (n18 != 0) {
                    DecoStats.AP_FAST_OUT_N.addAndGet(n18);
                }
                if (n19 != 0) {
                    DecoStats.AP_SLOW_N.addAndGet(n19);
                }
                if (n20 != 0) {
                    DecoStats.AP_MARK_N.addAndGet(n20);
                }
                if (n21 != 0) {
                    DecoStats.AP_REC_N.addAndGet(n21);
                }
                if (l10 != 0L) {
                    DecoStats.AP_FAST_NS.addAndGet(l10);
                }
                if (l11 != 0L) {
                    DecoStats.AP_SLOW_NS.addAndGet(l11);
                }
                if (l12 != 0L) {
                    DecoStats.AP_MARK_NS.addAndGet(l12);
                }
                l4 += System.nanoTime() - l9;
                n7 += n12;
                DecoDriver.recordSeg(cachedDeco, nArray2, 0, n12);
                n8 += n10;
                if (n11 == 1) {
                    long l19 = System.nanoTime();
                    if (SNAP_POOL_ON) {
                        ChunkGenNative.decoSnapPoolClear(l);
                    }
                    n14 = nArray[n8 * 2];
                    n13 = nArray[n8 * 2 + 1];
                    DecoDriver.recordDeleg(cachedDeco, PLAN[n14][n13], n14, n13);
                    this.delegateVanilla(PLAN[n14][n13], n14, n13, l2, n2, n3, n4);
                    ChunkGenNative.decoDelegateMark(l);
                    DecoStats.DELEGATE_TOTAL.addAndGet(System.nanoTime() - l19);
                    DecoStats.DELEGATE_COUNT.incrementAndGet();
                    DecoStats.DELEGATE_NAMES.merge(PLAN[n14][n13], 1L, Long::sum);
                    ++n8;
                } else if (n11 == 4) {
                    LOG.warning("deco: batch panic at run " + n8 + " \u2014 skipped, batch continues");
                    ++n8;
                }
                if (n10 != 0 || n11 != 0 && (n11 != 3 || n12 != 0)) continue;
                if (SNAP_POOL_ON) {
                    ChunkGenNative.decoSnapTakeTouched(l);
                    ChunkGenNative.decoSnapPoolClear(l);
                }
                LOG.warning("deco: S1 batch stall (done=" + n10 + " kind=" + n11 + ") \u2014 per-feature fallback at run " + n8);
                break;
            }
            LOG.warning("deco: decoRunBatch hard failure (n=" + n9 + " done=" + n10 + ") \u2014 per-feature fallback at run " + n8);
            break;
        }
        DecoStats.RUN_TOTAL.addAndGet(l3);
        DecoStats.APPLY_TOTAL.addAndGet(l4);
        if (n8 < n6) {
            n7 += this.runPerFeature(l, l2, n2, n3, n4, n5, nArray, n6, n8, nArray2, nArray3, bl, cachedDeco);
        }
        return n7;
    }

    private void delegateVanilla(String string, int n, int n2, long l, int n3, int n4, int n5) {
        if (NMS_GEN != null && this.reg() != null) {
            try {
                Object object;
                Holder.Reference reference = DELEGATE_HOLDER.get(string);
                if (reference == null) {
                    if (DELEGATE_MISSING.contains(string)) {
                        return;
                    }
                    object = this.reg().registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).get(Identifier.parse((String)string));
                    if (((Optional)object).isEmpty()) {
                        LOG.warning("deco delegate: placed feature missing in registry: " + string);
                        DELEGATE_MISSING.add(string);
                        return;
                    }
                    reference = (Holder.Reference)((Optional)object).get();
                    DELEGATE_HOLDER.put(string, (Holder.Reference<PlacedFeature>)reference);
                }
                object = new WorldgenRandom((RandomSource)new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
                object.setFeatureSeed(l, n2, n);
                new FeaturePlacer((WorldGenLevel)this.reg(), NMS_GEN).placeWithBiomeCheck((PlacedFeature)reference.value(), (RandomSource)object, new BlockPos(n3, n4, n5));
            }
            catch (Throwable throwable) {
                LOG.warning("deco delegate failed for " + string + ": " + String.valueOf(throwable));
            }
        }
    }

    private void runStructures(long l, int n, int n2) {
        this.runStructuresIn(this.reg(), l, n, n2);
    }

    private void runStructuresIn(WorldGenRegion worldGenRegion, long l, int n, int n2) {
        if (NMS_GEN != null && worldGenRegion != null) {
            long l2 = System.nanoTime();
            boolean bl = false;
            long l3 = System.nanoTime();
            block12: for (int i = -1; i <= 1 && !bl; ++i) {
                for (int j = -1; j <= 1; ++j) {
                    if (worldGenRegion.getChunk(n + j, n2 + i).getAllReferences().size() <= 0) continue;
                    bl = true;
                    continue block12;
                }
            }
            DecoStats.STRUCT_GATE_NS.addAndGet(System.nanoTime() - l3);
            if (bl) {
                long l4 = System.nanoTime();
                try {
                    Object object;
                    Registry registry;
                    Map<Integer, List<Structure>> map = STRUCT_BY_STEP;
                    if (map == null) {
                        registry = worldGenRegion.registryAccess().lookupOrThrow(Registries.STRUCTURE);
                        STRUCT_BY_STEP = map = registry.stream().collect(Collectors.groupingBy(structure -> structure.step().ordinal()));
                        object = new HashMap();
                        for (ResourceKey resourceKey : registry.registryKeySet()) {
                            ((HashMap)object).put((Structure)registry.getValue(resourceKey), resourceKey.toString());
                        }
                        STRUCT_NAMES = object;
                    }
                    registry = new WorldgenRandom((RandomSource)new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
                    object = SectionPos.of((ChunkPos)new ChunkPos(n, n2), (int)worldGenRegion.getMinSectionY());
                    DecoStats.STRUCT_PRE_NS.addAndGet(System.nanoTime() - l4);
                    DecoStats.STRUCT_PRE_N.incrementAndGet();
                    long l5 = System.nanoTime();
                    StructureManager structureManager = worldGenRegion.getLevel().structureManager().forWorldGenRegion(worldGenRegion);
                    if (!structureManager.shouldGenerateStructures()) {
                        return;
                    }
                    BoundingBox boundingBox = this.writableAreaIn(worldGenRegion);
                    int n3 = Math.max(GenerationStep.Decoration.values().length, PLAN.length);
                    DecoStats.STRUCT_SETUP_NS.addAndGet(System.nanoTime() - l5);
                    long l6 = System.nanoTime();
                    boolean bl2 = false;
                    FfCtx ffCtx = FF_MODE > 0 ? FfCtx.of(worldGenRegion) : null;
                    block15: for (int i = 0; i < n3; ++i) {
                        int n4 = 0;
                        for (Structure structure2 : map.getOrDefault(i, List.of())) {
                            registry.setFeatureSeed(l, n4, i);
                            try {
                                worldGenRegion.setCurrentlyGenerating(() -> DecoDriver.structName(structure2));
                            }
                            catch (Throwable throwable) {
                                // empty catch block
                            }
                            long l7 = System.nanoTime();
                            List list = structureManager.startsForStructure(n, n2, structure2);
                            DecoStats.STRUCT_STARTS_NS.addAndGet(System.nanoTime() - l7);
                            DecoStats.STRUCT_START_CALLS.incrementAndGet();
                            for (StructureStart structureStart : list) {
                                long l8 = System.nanoTime();
                                if (FF_MODE > 0 && DecoDriver.ffWouldThrowFirstQuery(structureStart, boundingBox, n, n2, ffCtx)) {
                                    if (FF_MODE == 2) {
                                        int[] nArray = DecoDriver.ffClipCenter(structureStart, boundingBox);
                                        int n5 = nArray == null ? -1 : Math.max(Math.abs(nArray[0] - n), Math.abs(nArray[1] - n2));
                                        try {
                                            structureStart.placeInChunk((WorldGenLevel)worldGenRegion, structureManager, NMS_GEN, (RandomSource)registry, boundingBox, new ChunkPos(n, n2));
                                            DecoStats.STRUCT_PLACE_NS.addAndGet(System.nanoTime() - l8);
                                            LOG.log(Level.SEVERE, "[ff-verify] MISMATCH: expected throw at chunk " + n + "," + n2 + " dist=" + n5 + " depSize=" + ffCtx.depSize() + " \u2014 call SUCCEEDED (would have been wrongly skipped)");
                                            DecoStats.STRUCT_FF_MISMATCH.incrementAndGet();
                                        }
                                        catch (Throwable throwable) {
                                            DecoStats.STRUCT_PLACE_ABORT_NS.addAndGet(System.nanoTime() - l8);
                                            DecoStats.STRUCT_ABORT_N.incrementAndGet();
                                            String string = throwable.getStackTrace().length > 0 ? throwable.getStackTrace()[0].getClassName() : "";
                                            boolean bl3 = false;
                                            for (StackTraceElement stackTraceElement : throwable.getStackTrace()) {
                                                if (stackTraceElement.getClassName().endsWith("WorldGenRegion") && stackTraceElement.getMethodName().equals("getChunk")) {
                                                    bl3 = true;
                                                    break;
                                                }
                                                if (stackTraceElement.getMethodName().equals("postProcess")) break;
                                            }
                                            if (!bl3) {
                                                LOG.log(Level.SEVERE, "[ff-verify] MISMATCH: throw origin not WorldGenRegion.getChunk at chunk " + n + "," + n2 + " top=" + string);
                                                DecoStats.STRUCT_FF_MISMATCH.incrementAndGet();
                                            }
                                            LOG.log(Level.INFO, "[ff-verify] ok chunk=" + n + "," + n2 + " dist=" + n5 + " depSize=" + ffCtx.depSize() + " top=" + string);
                                            throw throwable;
                                        }
                                        DecoStats.STRUCT_FF_N.incrementAndGet();
                                        continue;
                                    }
                                    DecoStats.STRUCT_FF_N.incrementAndGet();
                                    bl2 = true;
                                    break block15;
                                }
                                try {
                                    structureStart.placeInChunk((WorldGenLevel)worldGenRegion, structureManager, NMS_GEN, (RandomSource)registry, boundingBox, new ChunkPos(n, n2));
                                    DecoStats.STRUCT_PLACE_NS.addAndGet(System.nanoTime() - l8);
                                }
                                catch (Throwable throwable) {
                                    DecoStats.STRUCT_PLACE_ABORT_NS.addAndGet(System.nanoTime() - l8);
                                    DecoStats.STRUCT_ABORT_N.incrementAndGet();
                                    if (FF_MODE > 0 && DecoStats.STRUCT_ABORT_N.get() <= 3L) {
                                        Object object2;
                                        ChunkStatus chunkStatus;
                                        Object object3;
                                        int n6;
                                        Object object42;
                                        List list2 = structureStart.getPieces();
                                        int n7 = 0;
                                        Object object5 = null;
                                        for (Object object42 : list2) {
                                            if (!object42.getBoundingBox().intersects(boundingBox)) continue;
                                            ++n7;
                                            if (object5 != null) continue;
                                            object5 = object42;
                                        }
                                        String string = object5 == null ? "none" : object5.getClass().getSimpleName();
                                        object42 = DecoDriver.ffClipCenter(structureStart, boundingBox);
                                        int n8 = n6 = object42 == null ? -1 : Math.max(Math.abs((int)(object42[0] - n)), Math.abs((int)(object42[1] - n2)));
                                        if (ffCtx == null || object42 == null) {
                                            object3 = "no-ctx/cc=null";
                                        } else {
                                            try {
                                                chunkStatus = n6 < ffCtx.depSize() ? ffCtx.deps().get(n6) : null;
                                                Object object6 = "";
                                                try {
                                                    object2 = ffCtx.cache().get((int)object42[0], (int)object42[1]);
                                                }
                                                catch (Throwable throwable2) {
                                                    object2 = null;
                                                    object6 = " EXC=" + throwable2.getClass().getSimpleName() + ":" + throwable2.getMessage();
                                                }
                                                object3 = "req=" + (chunkStatus == null ? "null" : chunkStatus.toString().replaceAll(".*\\$|.*status\\.", "")) + " chunk=" + (object2 == null ? "null" : object2.getClass().getSimpleName()) + " intDist=" + (chunkStatus == null ? -1 : (ChunkStatus.BIOMES.isOrBefore(chunkStatus) ? 1 : 0)) + (String)object6;
                                            }
                                            catch (Throwable throwable3) {
                                                object3 = "predEXC=" + String.valueOf(throwable3);
                                            }
                                        }
                                        LOG.log(Level.INFO, "[ff-diag] chunk=" + n + "," + n2 + " pieces=" + list2.size() + " inter=" + n7 + " p0=" + (String)string + " clipDist=" + n6 + " depSize=" + (ffCtx == null ? -1 : ffCtx.depSize()) + " [" + (String)object3 + "] exc=" + throwable.getClass().getSimpleName() + " top=" + (throwable.getStackTrace().length > 0 ? throwable.getStackTrace()[0].getClassName() : ""));
                                        if (throwable instanceof ReportedException) {
                                            chunkStatus = (ReportedException)throwable;
                                            if (DecoStats.STRUCT_ABORT_N.get() <= 2L) {
                                                object2 = chunkStatus.getReport().getDetails();
                                                object2 = ((String)object2).length() > 400 ? ((String)object2).substring(0, 400) : object2;
                                                LOG.log(Level.INFO, "[ff-diag] report: " + ((String)object2).replace("\n", " ; "));
                                            }
                                        }
                                    }
                                    throw throwable;
                                }
                            }
                            ++n4;
                            DecoStats.STRUCT_ITER.incrementAndGet();
                        }
                    }
                    if (!bl2) {
                        DecoStats.STRUCT_LOOP_NS.addAndGet(System.nanoTime() - l6);
                    }
                }
                catch (Throwable throwable) {
                    long l9 = System.nanoTime();
                    LOG.log(Level.WARNING, "deco structures failed (chunk " + n + "," + n2 + ")", throwable);
                    DecoStats.STRUCT_CATCH_NS.addAndGet(System.nanoTime() - l9);
                }
                DecoStats.STRUCT_FUNC_NS.addAndGet(System.nanoTime() - l2);
            }
        }
    }

    private static String structName(Structure structure) {
        String string = STRUCT_NAMES.get(structure);
        return string != null ? string : structure.toString();
    }

    private BoundingBox writableArea() {
        return this.writableAreaIn(this.reg());
    }

    private BoundingBox writableAreaIn(WorldGenRegion worldGenRegion) {
        ChunkPos chunkPos = worldGenRegion.getCenter();
        int n = chunkPos.getMinBlockX();
        int n2 = chunkPos.getMinBlockZ();
        return new BoundingBox(n, worldGenRegion.getMinY() + 1, n2, n + 15, worldGenRegion.getMinY() + worldGenRegion.getHeight() - 1, n2 + 15);
    }

    private int PLAN_TOTAL() {
        String[][] stringArray = PLAN;
        int n = 0;
        for (String[] stringArray2 : stringArray) {
            n += stringArray2.length;
        }
        return n;
    }

    static boolean applyOpStatic(WorldGenRegion worldGenRegion, int n, int n2, int[] nArray, int n3) {
        int n4 = nArray[n3];
        int n5 = nArray[n3 + 1];
        int n6 = nArray[n3 + 2];
        int n7 = nArray[n3 + 3];
        int n8 = nArray[n3 + 4];
        int n9 = nArray[n3 + 5];
        String[] stringArray = STATES;
        if ((n8 & 0x20) != 0) {
            ChunkAccess chunkAccess = worldGenRegion.getChunk(n + n4 >> 4, n2 + n6 >> 4);
            chunkAccess.markPosForPostProcessing(new BlockPos(n + n4, n5, n2 + n6));
            return false;
        }
        if (n7 >= 0 && n7 < stringArray.length) {
            SpawnerBlockEntity spawnerBlockEntity;
            BlockEntity blockEntity;
            int n10;
            BlockState blockState;
            BlockState[] blockStateArray = STATE_FAST;
            BlockState blockState2 = blockState = blockStateArray != null && n7 < blockStateArray.length ? blockStateArray[n7] : DecoDriver.state(stringArray[n7]);
            if (blockState == null) {
                return false;
            }
            if ((n8 & 2) != 0) {
                try {
                    n10 = n8 >> 2 & 3;
                    blockState = (BlockState)blockState.trySetValue((Property)RotatedPillarBlock.AXIS, (Comparable)AXES[n10]);
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
            }
            if ((n8 & 2) == 0 && (n8 & 0xC0) == 0 && n9 != 0) {
                try {
                    n10 = n9 & 0xF;
                    if (n10 >= 1 && n10 <= 7) {
                        blockState = (BlockState)blockState.trySetValue((Property)BlockStateProperties.DISTANCE, (Comparable)Integer.valueOf(n10));
                    }
                    if ((n9 & 0x10) != 0) {
                        blockState = (BlockState)blockState.trySetValue((Property)BlockStateProperties.WATERLOGGED, (Comparable)Boolean.TRUE);
                    }
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
            }
            if ((n8 & 0x10) != 0) {
                ChunkAccess chunkAccess = worldGenRegion.getChunk(n + n4 >> 4, n2 + n6 >> 4);
                int n11 = worldGenRegion.getSectionIndex(n5);
                if (n11 >= 0 && n11 < chunkAccess.getSectionsCount()) {
                    LevelChunkSection levelChunkSection = chunkAccess.getSection(n11);
                    levelChunkSection.setBlockState(n + n4 & 0xF, n5 & 0xF, n2 + n6 & 0xF, blockState, false);
                    return true;
                }
                return false;
            }
            BlockPos blockPos = new BlockPos(n + n4, n5, n2 + n6);
            worldGenRegion.setBlock(blockPos, blockState, 2);
            if ((n8 & 0x40) != 0) {
                try {
                    blockEntity = worldGenRegion.getBlockEntity(blockPos);
                    if (blockEntity instanceof SpawnerBlockEntity) {
                        spawnerBlockEntity = (SpawnerBlockEntity)blockEntity;
                        switch (n9 >> 8 & 0xFF) {
                            case 0: {
                                EntityType entityType = EntityTypes.SKELETON;
                                break;
                            }
                            case 1: 
                            case 2: {
                                EntityType entityType = EntityTypes.ZOMBIE;
                                break;
                            }
                            case 3: {
                                EntityType entityType = EntityTypes.SPIDER;
                                break;
                            }
                            default: {
                                EntityType entityType = blockEntity = null;
                            }
                        }
                        if (blockEntity != null) {
                            spawnerBlockEntity.setEntityId((EntityType)blockEntity, RandomSource.create());
                        }
                    }
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
            }
            if ((n8 & 0x80) != 0) {
                try {
                    blockEntity = worldGenRegion.getBlockEntity(blockPos);
                    if (blockEntity instanceof RandomizableContainer) {
                        spawnerBlockEntity = (RandomizableContainer)blockEntity;
                        spawnerBlockEntity.setLootTable(BuiltInLootTables.SIMPLE_DUNGEON, 0L);
                    }
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
            }
            if ((n8 & 1) != 0) {
                worldGenRegion.scheduleTick(blockPos, blockState.getBlock(), 0);
            }
            return true;
        }
        return false;
    }

    private static BlockState state(String string) {
        BlockState blockState = STATE_CACHE.get(string);
        if (blockState != null) {
            return blockState;
        }
        try {
            String string2 = string;
            String string3 = null;
            int n = string.indexOf(91);
            if (n >= 0 && string.endsWith("]")) {
                string2 = string.substring(0, n);
                string3 = string.substring(n + 1, string.length() - 1);
            }
            String string4 = string2;
            Identifier identifier = Identifier.parse((String)string4);
            BlockState blockState2 = ((Block)((Holder.Reference)BuiltInRegistries.BLOCK.get(identifier).orElseThrow(() -> new IllegalStateException("unknown block " + string4))).value()).defaultBlockState();
            if (string3 != null && !string3.isEmpty()) {
                block2: for (String string5 : string3.split(",")) {
                    int n2 = string5.indexOf(61);
                    if (n2 <= 0) continue;
                    String string6 = string5.substring(0, n2);
                    String string7 = string5.substring(n2 + 1);
                    for (Property property : blockState2.getProperties()) {
                        if (!property.getName().equals(string6)) continue;
                        blockState2 = DecoDriver.setValue(blockState2, property, string7);
                        continue block2;
                    }
                }
            }
            STATE_CACHE.put(string, blockState2);
            return blockState2;
        }
        catch (Throwable throwable) {
            LOG.warning("deco: state parse failed '" + string + "': " + String.valueOf(throwable));
            STATE_CACHE.put(string, null);
            return null;
        }
    }

    private static BlockState setValue(BlockState blockState, Property property, String string) {
        return (BlockState)blockState.setValue(property, (Comparable)property.getValue(string).orElse(null));
    }

    private static long chunkKey(int n, int n2) {
        return (long)n << 32 | (long)n2 & 0xFFFFFFFFL;
    }

    private Set<String> chunkBiomes(int n, int n2) {
        long l = DecoDriver.chunkKey(n, n2);
        Set<String> set = this.CHUNK_BIOMES.get(l);
        if (set != null) {
            return set;
        }
        Set<String> set2 = POSSIBLE_BIOMES;
        HashSet<String> hashSet = new HashSet<String>();
        ChunkAccess chunkAccess = this.reg().getChunk(n, n2);
        ArrayList<Holder> arrayList = new ArrayList<Holder>(8);
        for (LevelChunkSection levelChunkSection : chunkAccess.getSections()) {
            Object object;
            arrayList.clear();
            try {
                PalettedContainer palettedContainer = (PalettedContainer)F_BIOMES.get(levelChunkSection);
                PalettedContainer.Data data = palettedContainer.data;
                object = (Palette)F_PALETTE.get(data);
                int n3 = object.getSize();
                for (int i = 0; i < n3; ++i) {
                    Holder holder;
                    Object object2 = object.valueFor(i);
                    Holder holder2 = object2 instanceof Holder ? (holder = (Holder)object2) : (Holder)object2;
                    arrayList.add(holder2);
                }
            }
            catch (Throwable throwable) {
                levelChunkSection.getBiomes().getAll(arrayList::add);
            }
            for (Holder holder : arrayList) {
                object = this.biomeKey((Biome)holder.value());
                if (set2 != null && !set2.contains(object)) continue;
                hashSet.add((String)object);
            }
        }
        if (this.CHUNK_BIOMES.size() > 128) {
            this.CHUNK_BIOMES.clear();
        }
        this.CHUNK_BIOMES.put(l, hashSet);
        return hashSet;
    }

    private String[] regionBiomes(int n, int n2) {
        TreeSet<String> treeSet = new TreeSet<String>();
        for (int i = -1; i <= 1; ++i) {
            for (int j = -1; j <= 1; ++j) {
                treeSet.addAll(this.chunkBiomes(n + i, n2 + j));
            }
        }
        return treeSet.toArray(new String[0]);
    }

    private String biomeKey(Biome biome) {
        String string = this.BIOME_KEY_CACHE.get(biome);
        if (string != null) {
            return string;
        }
        String string2 = this.reg().registryAccess().lookupOrThrow(Registries.BIOME).getKey((Object)biome).toString();
        this.BIOME_KEY_CACHE.put(biome, string2);
        return string2;
    }

    public int height(int n, int n2, int n3) {
        DecoStats.UP_HEIGHT.incrementAndGet();
        if (n >= 0 && n < DecoStats.UP_H_TY.length) {
            DecoStats.UP_H_TY[n].incrementAndGet();
        }
        if (n != 0 && n != 2) {
            return this.scanHeight(TYPES[n], n2, n3);
        }
        ChunkAccess chunkAccess = this.reg().getChunk(n2 >> 4, n3 >> 4);
        return chunkAccess.getHeight(TYPES[n], n2 & 0xF, n3 & 0xF) + 1;
    }

    private int scanHeight(Heightmap.Types types, int n, int n2) {
        int n3 = this.reg().getMaxY() - 1;
        int n4 = this.reg().getMinY();
        for (int i = n3; i >= n4; --i) {
            BlockState blockState = this.reg().getBlockState(new BlockPos(n, i, n2));
            boolean bl = switch (types) {
                case Heightmap.Types.WORLD_SURFACE, Heightmap.Types.WORLD_SURFACE_WG -> {
                    if (!blockState.isAir()) {
                        yield true;
                    }
                    yield false;
                }
                case Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.MOTION_BLOCKING -> {
                    if (blockState.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) || !blockState.getFluidState().isEmpty()) {
                        yield true;
                    }
                    yield false;
                }
                case Heightmap.Types.OCEAN_FLOOR_WG -> blockState.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP);
                case Heightmap.Types.MOTION_BLOCKING_NO_LEAVES -> {
                    if (blockState.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) && !blockState.is(BlockTags.LEAVES) || !blockState.getFluidState().isEmpty()) {
                        yield true;
                    }
                    yield false;
                }
                default -> throw new MatchException(null, null);
            };
            if (!bl) continue;
            return i + 1;
        }
        return n4;
    }

    public int freezeChecks(int n, int n2) {
        DecoStats.UP_FREEZE.incrementAndGet();
        WorldGenRegion worldGenRegion = this.reg();
        int n3 = worldGenRegion.getHeight(Heightmap.Types.MOTION_BLOCKING, n, n2);
        BlockPos blockPos = new BlockPos(n, n3, n2);
        BlockPos blockPos2 = blockPos.below();
        Biome biome = (Biome)worldGenRegion.getBiome(blockPos).value();
        byte by = 0;
        if (biome.shouldFreeze((LevelReader)worldGenRegion, blockPos2, false)) {
            worldGenRegion.setBlock(blockPos2, Blocks.ICE.defaultBlockState(), 2);
            by = (byte)(by | 1);
        }
        if (biome.shouldSnow((LevelReader)worldGenRegion, blockPos)) {
            worldGenRegion.setBlock(blockPos, Blocks.SNOW.defaultBlockState(), 2);
            by = (byte)(by | 2);
            BlockState blockState = worldGenRegion.getBlockState(blockPos2);
            if (blockState.hasProperty((Property)BlockStateProperties.SNOWY)) {
                worldGenRegion.setBlock(blockPos2, (BlockState)blockState.setValue((Property)BlockStateProperties.SNOWY, (Comparable)Boolean.TRUE), 2);
                by = (byte)(by | 4);
            }
        }
        return by | n3 + 4096 << 3;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static long biomeCap(Biome biome) {
        IdentityHashMap<Biome, Long> identityHashMap = BIOME_CAPS;
        synchronized (identityHashMap) {
            long l;
            Long l2 = BIOME_CAPS.get(biome);
            if (l2 != null) {
                return l2;
            }
            try {
                float f = biome.climateSettings.temperature();
                boolean bl = biome.hasPrecipitation();
                l = f < 0.15f ? (bl ? 3L : 1L) : 0L;
            }
            catch (Throwable throwable) {
                l = 3L;
            }
            BIOME_CAPS.put(biome, l);
            return l;
        }
    }

    public float[] freezeClimates(String[] stringArray) {
        float[] fArray = new float[stringArray.length * 3];
        for (int i = 0; i < stringArray.length; ++i) {
            float[] fArray2 = FREEZE_CLIMATES.get(stringArray[i]);
            if (fArray2 == null) {
                try {
                    Biome biome = (Biome)this.reg().registryAccess().lookupOrThrow(Registries.BIOME).getValue(Identifier.parse((String)stringArray[i]));
                    fArray2 = biome == null ? new float[]{Float.NaN, 0.0f, 0.0f} : new float[]{biome.climateSettings.temperature(), biome.climateSettings.temperatureModifier() == Biome.TemperatureModifier.FROZEN ? 1 : 0, biome.hasPrecipitation() ? 1 : 0};
                }
                catch (Throwable throwable) {
                    fArray2 = new float[]{Float.NaN, 0.0f, 0.0f};
                }
                FREEZE_CLIMATES.put(stringArray[i], fArray2);
            }
            fArray[i * 3] = fArray2[0];
            fArray[i * 3 + 1] = fArray2[1];
            fArray[i * 3 + 2] = fArray2[2];
        }
        return fArray;
    }

    public int[] freezeHeights(int n, int n2) {
        ChunkAccess chunkAccess = this.reg().getChunk(n, n2);
        Heightmap heightmap = (Heightmap)chunkAccess.heightmaps.get(Heightmap.Types.MOTION_BLOCKING);
        int[] nArray = new int[256];
        for (int i = 0; i < 256; ++i) {
            nArray[i] = heightmap.getFirstAvailable(i & 0xF, i >> 4);
        }
        return nArray;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public int[] freezeChecksBatch(int n, int n2) {
        int[] nArray;
        long l = System.nanoTime();
        try {
            int[] nArray2 = new int[256];
            WorldGenRegion worldGenRegion = this.reg();
            int n3 = worldGenRegion.getSeaLevel();
            long l2 = Long.MIN_VALUE;
            Heightmap heightmap = null;
            ChunkAccess chunkAccess = null;
            for (int i = 0; i < 256; ++i) {
                int n4;
                BlockPos blockPos;
                Biome biome;
                long l3;
                int n5 = n + (i & 0xF);
                int n6 = n5 >> 4;
                int n7 = n2 + (i >> 4);
                int n8 = n7 >> 4;
                long l4 = (long)n6 << 32 | (long)n8 & 0xFFFFFFFFL;
                if (l4 != l2) {
                    chunkAccess = worldGenRegion.getChunk(n6, n8);
                    heightmap = (Heightmap)chunkAccess.heightmaps.get(Heightmap.Types.MOTION_BLOCKING);
                    l2 = l4;
                }
                if ((l3 = DecoDriver.biomeCap(biome = (Biome)worldGenRegion.getBiome(blockPos = new BlockPos(n5, n4 = heightmap != null ? heightmap.getFirstAvailable(n5 & 0xF, n7 & 0xF) : worldGenRegion.getHeight(Heightmap.Types.MOTION_BLOCKING, n5, n7), n7)).value())) == 0L) {
                    DecoStats.UP_FREEZE.incrementAndGet();
                    nArray2[i] = 32768;
                    continue;
                }
                DecoStats.UP_FREEZE.incrementAndGet();
                BlockPos blockPos2 = blockPos.below();
                byte by = 0;
                if (biome.shouldFreeze((LevelReader)worldGenRegion, blockPos2, false)) {
                    worldGenRegion.setBlock(blockPos2, Blocks.ICE.defaultBlockState(), 2);
                    by = (byte)(by | 1);
                }
                if (biome.shouldSnow((LevelReader)worldGenRegion, blockPos)) {
                    worldGenRegion.setBlock(blockPos, Blocks.SNOW.defaultBlockState(), 2);
                    by = (byte)(by | 2);
                    BlockState blockState = worldGenRegion.getBlockState(blockPos2);
                    if (blockState.hasProperty((Property)BlockStateProperties.SNOWY)) {
                        worldGenRegion.setBlock(blockPos2, (BlockState)blockState.setValue((Property)BlockStateProperties.SNOWY, (Comparable)Boolean.TRUE), 2);
                        by = (byte)(by | 4);
                    }
                }
                nArray2[i] = by | n4 + 4096 << 3;
            }
            nArray = nArray2;
        }
        finally {
            DecoStats.FREEZE_TOTAL.addAndGet(System.nanoTime() - l);
            DecoStats.FREEZE_CALLS.incrementAndGet();
        }
        return nArray;
    }

    public boolean stateIs(int n, int n2, int n3, String[] stringArray) {
        DecoStats.UP_STATE_IS.incrementAndGet();
        BlockState blockState = this.reg().getBlockState(new BlockPos(n, n2, n3));
        String string = BuiltInRegistries.BLOCK.getKey((Object)blockState.getBlock()).toString();
        for (String string2 : stringArray) {
            if (!string.equals(string2)) continue;
            return true;
        }
        return false;
    }

    public boolean fluidIs(int n, int n2, int n3, String[] stringArray) {
        DecoStats.UP_FLUID_IS.incrementAndGet();
        BlockState blockState = this.reg().getBlockState(new BlockPos(n, n2, n3));
        String string = BuiltInRegistries.FLUID.getKey((Object)blockState.getFluidState().getType()).toString();
        for (String string2 : stringArray) {
            if (!string.equals(string2)) continue;
            return true;
        }
        return false;
    }

    public boolean isAir(int n, int n2, int n3) {
        DecoStats.UP_IS_AIR.incrementAndGet();
        return this.reg().getBlockState(new BlockPos(n, n2, n3)).isAir();
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean nameIsSolid(String string) {
        long l = System.nanoTime();
        try {
            BlockState blockState = DecoDriver.state(string);
            boolean bl = blockState != null && blockState.isSolid();
            return bl;
        }
        finally {
            DecoStats.UP_SOLID_NS.addAndGet(System.nanoTime() - l);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean tagIs(int n, int n2, int n3, String string) {
        long l = System.nanoTime();
        try {
            BlockState blockState = this.reg().getBlockState(new BlockPos(n, n2, n3));
            boolean bl = blockState.is(TagKey.create((ResourceKey)Registries.BLOCK, (Identifier)Identifier.parse((String)string)));
            return bl;
        }
        finally {
            DecoStats.UP_TAG_NS.addAndGet(System.nanoTime() - l);
        }
    }

    public String[] tagMembers(String string) {
        TagKey tagKey = TagKey.create((ResourceKey)Registries.BLOCK, (Identifier)Identifier.parse((String)string));
        ArrayList<String> arrayList = new ArrayList<String>(48);
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!block.defaultBlockState().is(tagKey)) continue;
            arrayList.add(BuiltInRegistries.BLOCK.getKey((Object)block).toString());
        }
        return arrayList.toArray(new String[0]);
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public String stateName(int n, int n2, int n3) {
        long l = System.nanoTime();
        try {
            BlockState blockState = this.reg().getBlockState(new BlockPos(n, n2, n3));
            String string = BuiltInRegistries.BLOCK.getKey((Object)blockState.getBlock()).toString();
            return string;
        }
        finally {
            DecoStats.UP_NAME_NS.addAndGet(System.nanoTime() - l);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public String stateFull(int n, int n2, int n3) {
        long l = System.nanoTime();
        try {
            String string = DecoDriver.stateFullString(this.reg().getBlockState(new BlockPos(n, n2, n3)));
            return string;
        }
        finally {
            DecoStats.UP_NAME_NS.addAndGet(System.nanoTime() - l);
        }
    }

    static String stateFullString(BlockState blockState) {
        String string = STATE_FULL.get(blockState);
        if (string == null) {
            StringBuilder stringBuilder = new StringBuilder(BuiltInRegistries.BLOCK.getKey((Object)blockState.getBlock()).toString());
            Collection collection = blockState.getProperties();
            if (!collection.isEmpty()) {
                stringBuilder.append('[');
                boolean bl = true;
                for (Property property : collection) {
                    if (!bl) {
                        stringBuilder.append(',');
                    }
                    bl = false;
                    stringBuilder.append(property.getName()).append('=').append(blockState.getValue(property).toString());
                }
                stringBuilder.append(']');
            }
            string = stringBuilder.toString();
            STATE_FULL.putIfAbsent(blockState, string);
        }
        return string;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean isSolidRender(int n, int n2, int n3) {
        long l = System.nanoTime();
        try {
            BlockState blockState = this.reg().getBlockState(new BlockPos(n, n2, n3));
            boolean bl = blockState.isSolidRender();
            return bl;
        }
        finally {
            DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - l);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean isReplaceable(int n, int n2, int n3) {
        DecoStats.UP_OTHER.incrementAndGet();
        long l = System.nanoTime();
        try {
            boolean bl = this.reg().getBlockState(new BlockPos(n, n2, n3)).is(BlockTags.REPLACEABLE);
            return bl;
        }
        finally {
            DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - l);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean isSolid(int n, int n2, int n3) {
        DecoStats.UP_OTHER.incrementAndGet();
        long l = System.nanoTime();
        try {
            boolean bl = this.reg().getBlockState(new BlockPos(n, n2, n3)).isSolid();
            return bl;
        }
        finally {
            DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - l);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean hasSturdyFace(int n, int n2, int n3, int n4) {
        DecoStats.UP_OTHER.incrementAndGet();
        long l = System.nanoTime();
        try {
            boolean bl = this.reg().getBlockState(new BlockPos(n, n2, n3)).isFaceSturdy((BlockGetter)this.reg(), new BlockPos(n, n2, n3), DIRS[n4]);
            return bl;
        }
        finally {
            DecoStats.UP_FLAGQ_NS.addAndGet(System.nanoTime() - l);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean wouldSurvive(String string, int n, int n2, int n3) {
        DecoStats.UP_CAN_SURVIVE.incrementAndGet();
        long l = System.nanoTime();
        try {
            boolean bl;
            BlockState blockState = DecoDriver.state(string);
            boolean bl2 = bl = blockState != null && blockState.canSurvive((LevelReader)this.reg(), new BlockPos(n, n2, n3));
            if (SURVIVE_HIST_ON) {
                BlockState blockState2 = this.reg().getBlockState(new BlockPos(n, n2 - 1, n3));
                DecoStats.surviveSample(string, bl, BuiltInRegistries.BLOCK.getKey((Object)blockState2.getBlock()).toString());
            }
            boolean bl3 = bl;
            return bl3;
        }
        finally {
            DecoStats.UP_SURVIVE_NS.addAndGet(System.nanoTime() - l);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public boolean biomeHasFeature(int n, int n2, int n3, String string) {
        DecoStats.UP_OTHER.incrementAndGet();
        DecoStats.UP_BIOFT.incrementAndGet();
        long l = System.nanoTime();
        try {
            Map<String, Set<String>> map;
            Holder holder = this.reg().getBiomeManager().getBiome(new BlockPos(n, n2, n3));
            String string2 = this.biomeKey((Biome)holder.value());
            if (System.getenv("CRUS_BIOMECHK") != null && DecoStats.UP_OTHER.get() < 200000L && (string2.endsWith("test_a") || string2.endsWith("test_b")) && DecoStats.BIOMECHK_LOG.incrementAndGet() <= 8L) {
                LOG.info("[biomechk-java] (" + n + "," + n2 + "," + n3 + ") biome=" + string2 + " minSecY=" + this.reg().getMinSectionY());
            }
            if (n == 1615 && n3 == 1612 || n == 1612 && n3 == 1665 || n == 1612 && n3 == 1673) {
                LOG.info("[f1trace] biomeHasFeature " + string + " (" + n + "," + n2 + "," + n3 + ") biome=" + string2);
            }
            if ((map = BIOME_FEATURES) == null) {
                boolean bl = false;
                return bl;
            }
            Set<String> set = map.get(string2);
            boolean bl = set != null && set.contains(string);
            return bl;
        }
        finally {
            DecoStats.UP_BIOME_NS.addAndGet(System.nanoTime() - l);
        }
    }

    public boolean outsideBuildHeight(int n) {
        return n < this.reg().getMinY() || n >= this.reg().getMaxY();
    }

    private static StateMeta stateMeta(BlockState blockState) {
        StateMeta stateMeta = STATE_META.get(blockState);
        if (stateMeta == null) {
            String string = BuiltInRegistries.BLOCK.getKey((Object)blockState.getBlock()).toString();
            stateMeta = new StateMeta(DecoDriver.stateFlags(blockState), string);
            STATE_META.putIfAbsent(blockState, stateMeta);
        }
        return stateMeta;
    }

    private static int stateFlags(BlockState blockState) {
        short s = 0;
        if (blockState.isAir()) {
            s = (short)(s | 1);
        }
        if (blockState.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP)) {
            s = (short)(s | 2);
        }
        if (!blockState.getFluidState().isEmpty()) {
            s = (short)(s | 4);
            if (blockState.getFluidState().is((Fluid)Fluids.WATER)) {
                s = (short)(s | 0x400);
            }
            if (blockState.getFluidState().is((Fluid)Fluids.LAVA)) {
                s = (short)(s | 0x800);
            }
        }
        if (blockState.is(BlockTags.LEAVES)) {
            s = (short)(s | 8);
        }
        if (blockState.is(BlockTags.REPLACEABLE)) {
            s = (short)(s | 0x10);
        }
        if (blockState.isSolid()) {
            s = (short)(s | 0x20);
        }
        if (blockState.isSolidRender()) {
            s = (short)(s | 0x40);
        }
        if (blockState.isFaceSturdy((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.NORTH)) {
            s = (short)(s | 0x80);
        }
        if (blockState.isFaceSturdy((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.SOUTH)) {
            s = (short)(s | 0x100);
        }
        if (blockState.isFaceSturdy((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.EAST)) {
            s = (short)(s | 0x200);
        }
        if (blockState.isFaceSturdy((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.WEST)) {
            s = (short)(s | 0x1000);
        }
        if (blockState.isFaceSturdy((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)) {
            s = (short)(s | 0x2000);
        }
        if (blockState.isFaceSturdy((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.DOWN)) {
            s = (short)(s | 0x4000);
        }
        if (blockState.isCollisionShapeFullBlock((BlockGetter)EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
            s = (short)(s | 0x8000);
        }
        return s;
    }

    public int[] decoHeightmaps(int n, int n2) {
        DecoStats.SNAP_HM.incrementAndGet();
        ChunkAccess chunkAccess = this.reg().getChunk(n, n2);
        int[] nArray = new int[512];
        for (int n3 = 0; n3 <= 2; n3 = (int)((byte)(n3 + 2))) {
            int n4 = n3 / 2 * 256;
            for (int i = 0; i < 16; ++i) {
                for (int j = 0; j < 16; ++j) {
                    nArray[n4 + i * 16 + j] = chunkAccess.getHeight(TYPES[n3], j, i) + 1;
                }
            }
        }
        return nArray;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public byte[] decoSnapSection(int n, int n2, int n3) {
        byte[] byArray;
        long l = System.nanoTime();
        DecoStats.SNAP_SECTIONS.incrementAndGet();
        ByteBuffer byteBuffer = null;
        try {
            byteBuffer = this.decoSnapSection0(n, n2, n3);
            byArray = byteBuffer == null ? null : byteBuffer.array();
        }
        finally {
            DecoStats.SNAP_SECTION_NS.addAndGet(System.nanoTime() - l);
        }
        int n4 = byteBuffer == null ? -1 : byteBuffer.position();
        long l2 = -1L;
        if (byteBuffer != null) {
            CRC32 cRC32 = new CRC32();
            cRC32.update(byteBuffer.array(), 0, n4);
            l2 = cRC32.getValue();
        }
        DecoStats.diagLine("snap " + n + " " + n2 + " " + n3 + " len=" + n4 + " h=" + l2);
        return byArray;
    }

    static long snapHash(byte[] byArray) {
        CRC32 cRC32 = new CRC32();
        cRC32.update(byArray);
        return cRC32.getValue();
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public byte[] decoSnapSectionRange(int n, int n2, int n3, int n4) {
        byte[] byArray;
        long l = System.nanoTime();
        DecoStats.SNAP_SECTIONS.incrementAndGet();
        try {
            ByteBuffer byteBuffer = RANGE_BUF.get();
            if (byteBuffer.capacity() < 49152) {
                byteBuffer = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
                RANGE_BUF.set(byteBuffer);
            }
            byteBuffer.clear();
            for (int i = 0; i < n4; ++i) {
                ByteBuffer byteBuffer2 = this.decoSnapSection0(n, n2, n3 + i);
                if (byteBuffer2 == null) {
                    byteBuffer.putInt(0);
                    continue;
                }
                DecoStats.SNAP_SECTION_BLOCKS.incrementAndGet();
                byteBuffer.putInt(byteBuffer2.position());
                byteBuffer.put(byteBuffer2.array(), 0, byteBuffer2.position());
            }
            byArray = Arrays.copyOf(byteBuffer.array(), byteBuffer.position());
        }
        finally {
            DecoStats.SNAP_SECTION_NS.addAndGet(System.nanoTime() - l);
        }
        DecoStats.diagLine("snapr " + n + " " + n2 + " " + n3 + " n=" + n4 + " len=" + byArray.length + " h=" + DecoDriver.snapHash(byArray));
        return byArray;
    }

    public byte[] decoSnapBiome0(int n, int n2, int n3) {
        ChunkAccess chunkAccess = this.reg().getChunk(n, n2);
        int n4 = n3 - this.reg().getMinSectionY();
        ByteBuffer byteBuffer = DecoDriver.snapBuf(1024);
        byteBuffer.putInt(n3);
        if (n4 < 0 || n4 >= chunkAccess.getSectionsCount()) {
            byteBuffer.putInt(-1);
            return Arrays.copyOf(byteBuffer.array(), byteBuffer.position());
        }
        LevelChunkSection levelChunkSection = chunkAccess.getSection(n4);
        try {
            Object object;
            PalettedContainer palettedContainer = (PalettedContainer)F_BIOMES.get(levelChunkSection);
            PalettedContainer.Data data = palettedContainer.data;
            BitStorage bitStorage = (BitStorage)F_STORAGE.get(data);
            Palette palette = (Palette)F_PALETTE.get(data);
            int n5 = bitStorage.getBits();
            long[] lArray = bitStorage.getRaw();
            int n6 = palette.getSize();
            byteBuffer.putInt(n5);
            byteBuffer.putInt(n6);
            ArrayList<Holder> arrayList = new ArrayList<Holder>();
            HashMap<Holder, Object> hashMap = new HashMap<Holder, Object>();
            for (int i = 0; i < n6; ++i) {
                Object object2;
                Object object3;
                Object object4 = palette.valueFor(i);
                if (object4 instanceof Holder) {
                    object = object3 = (Holder)object4;
                } else {
                    object2 = (Holder)object4;
                    object = object2;
                }
                object3 = this.biomeKey((Biome)object.value());
                object2 = (Integer)hashMap.get(object3);
                if (object2 == null) {
                    object2 = arrayList.size();
                    hashMap.put((Holder)object3, object2);
                    arrayList.add((Holder)object3);
                }
                byteBuffer.putShort((short)((Integer)object2).intValue());
            }
            byteBuffer.putInt(lArray.length);
            DecoDriver.copyLongs(byteBuffer, lArray);
            byteBuffer.putInt(arrayList.size());
            for (String string : arrayList) {
                object = string.getBytes(StandardCharsets.UTF_8);
                byteBuffer.putShort((short)((Holder)object).length);
                byteBuffer.put((byte[])object);
            }
            return Arrays.copyOf(byteBuffer.array(), byteBuffer.position());
        }
        catch (Throwable throwable) {
            LOG.warning("deco snap: biome0 " + n + "," + n2 + "," + n3 + " failed: " + String.valueOf(throwable));
            return null;
        }
    }

    private static void copyLongs(ByteBuffer byteBuffer, long[] lArray) {
        if (U != null && byteBuffer.hasArray()) {
            U.copyMemory(lArray, L_BASE, byteBuffer.array(), B_BASE + (long)byteBuffer.arrayOffset() + (long)byteBuffer.position(), (long)lArray.length * 8L);
            byteBuffer.position(byteBuffer.position() + lArray.length * 8);
        } else {
            byteBuffer.asLongBuffer().put(lArray);
            byteBuffer.position(byteBuffer.position() + lArray.length * 8);
        }
    }

    private static ByteBuffer snapBuf(int n) {
        ByteBuffer byteBuffer = SNAP_BUF.get();
        if (byteBuffer.capacity() < n) {
            byteBuffer = ByteBuffer.allocate(Math.max(n, byteBuffer.capacity() * 2)).order(ByteOrder.LITTLE_ENDIAN);
            SNAP_BUF.set(byteBuffer);
        }
        byteBuffer.clear();
        return byteBuffer;
    }

    private ByteBuffer decoSnapSection0(int n, int n2, int n3) {
        ChunkAccess chunkAccess = this.reg().getChunk(n, n2);
        int n4 = n3 - this.reg().getMinSectionY();
        ByteBuffer byteBuffer = DecoDriver.snapBuf(16384);
        byteBuffer.putInt(n3);
        DecoStats.diagLine("snap0 " + n + " " + n3 + " " + n2);
        if (n4 >= 0 && n4 < chunkAccess.getSectionsCount()) {
            LevelChunkSection levelChunkSection = chunkAccess.getSection(n4);
            ArrayList<String> arrayList = new ArrayList<String>();
            ArrayList<String> arrayList2 = new ArrayList<String>();
            HashMap<String, Integer> hashMap = new HashMap<String, Integer>();
            PalettedContainer palettedContainer = levelChunkSection.getStates();
            try {
                Object object;
                Object object2;
                BlockState blockState;
                Object object3;
                PalettedContainer.Data data = palettedContainer.data;
                BitStorage bitStorage = (BitStorage)F_STORAGE.get(data);
                Palette palette = (Palette)F_PALETTE.get(data);
                int n5 = bitStorage.getBits();
                if (n5 == 0 && ((BlockState)palette.valueFor(0)).isAir()) {
                    byteBuffer.putInt(0);
                    byteBuffer.putInt(1);
                    byteBuffer.putShort((short)0);
                    byteBuffer.putShort((short)1);
                    byteBuffer.putInt(0);
                    arrayList.add("minecraft:air");
                    arrayList2.add("minecraft:air");
                } else {
                    object3 = bitStorage.getRaw();
                    int n6 = palette.getSize();
                    byteBuffer.putInt(n5);
                    byteBuffer.putInt(n6);
                    for (int i = 0; i < n6; ++i) {
                        blockState = (BlockState)palette.valueFor(i);
                        StateMeta stateMeta = DecoDriver.stateMeta(blockState);
                        object2 = stateMeta.key();
                        Integer n7 = (Integer)hashMap.get(object2);
                        if (n7 == null) {
                            n7 = arrayList.size();
                            hashMap.put((String)object2, n7);
                            arrayList.add((String)object2);
                        }
                        byteBuffer.putShort((short)n7.intValue());
                        byteBuffer.putShort((short)stateMeta.flags());
                        arrayList2.add(DecoDriver.stateFullString(blockState));
                    }
                    byteBuffer.putInt(((long[])object3).length);
                    DecoDriver.copyLongs(byteBuffer, object3);
                }
                object3 = (PalettedContainer)F_BIOMES.get(levelChunkSection);
                PalettedContainer.Data data2 = object3.data;
                BitStorage bitStorage2 = (BitStorage)F_STORAGE.get(data2);
                blockState = (Palette)F_PALETTE.get(data2);
                int n8 = bitStorage2.getBits();
                object2 = bitStorage2.getRaw();
                int n9 = blockState.getSize();
                byteBuffer.putInt(n8);
                byteBuffer.putInt(n9);
                ArrayList<Holder> arrayList3 = new ArrayList<Holder>();
                HashMap<Holder, Object> hashMap2 = new HashMap<Holder, Object>();
                for (int i = 0; i < n9; ++i) {
                    Object object4;
                    Object object5;
                    Object object6 = blockState.valueFor(i);
                    if (object6 instanceof Holder) {
                        object = object5 = (Holder)object6;
                    } else {
                        object4 = (Holder)object6;
                        object = object4;
                    }
                    object5 = this.biomeKey((Biome)object.value());
                    object4 = (Integer)hashMap2.get(object5);
                    if (object4 == null) {
                        object4 = arrayList3.size();
                        hashMap2.put((Holder)object5, object4);
                        arrayList3.add((Holder)object5);
                    }
                    byteBuffer.putShort((short)((Integer)object4).intValue());
                }
                byteBuffer.putInt(((Object)object2).length);
                DecoDriver.copyLongs(byteBuffer, (long[])object2);
                byteBuffer.putInt(arrayList.size());
                for (String string : arrayList) {
                    object = string.getBytes(StandardCharsets.UTF_8);
                    byteBuffer.putShort((short)((Holder)object).length);
                    byteBuffer.put((byte[])object);
                }
                byteBuffer.putInt(arrayList3.size());
                for (String string : arrayList3) {
                    object = string.getBytes(StandardCharsets.UTF_8);
                    byteBuffer.putShort((short)((Holder)object).length);
                    byteBuffer.put((byte[])object);
                }
                byteBuffer.putInt(arrayList2.size());
                for (String string : arrayList2) {
                    object = string.getBytes(StandardCharsets.UTF_8);
                    byteBuffer.putShort((short)((Holder)object).length);
                    byteBuffer.put((byte[])object);
                }
                return byteBuffer;
            }
            catch (Throwable throwable) {
                LOG.warning("deco snap: section " + n + "," + n2 + "," + n3 + " failed: " + String.valueOf(throwable));
                return null;
            }
        }
        byteBuffer.putInt(-1);
        return byteBuffer;
    }

    static {
        String string;
        STATE_CACHE = new HashMap<String, BlockState>();
        ACTIVE = false;
        TYPES = new Heightmap.Types[]{Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.WORLD_SURFACE, Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES};
        DIRS = new Direction[6];
        AXES = new Direction.Axis[]{Direction.Axis.X, Direction.Axis.Y, Direction.Axis.Z};
        SNAP_POOL_ON = "1".equals(System.getenv("CRUS_SNAP_POOL"));
        RECTPIN = !"0".equals(System.getenv("CRUS_POP_RECTPIN") == null ? "1" : System.getenv("CRUS_POP_RECTPIN").trim());
        FF_MODE = DecoDriver.initFFMode();
        FF_DEP_SIZE = -1;
        STRUCT_POOL_N = DecoDriver.initStructPool();
        STRUCT_POOL = STRUCT_POOL_N > 0 ? new ThreadPoolExecutor(STRUCT_POOL_N, STRUCT_POOL_N, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(), runnable -> {
            Thread thread = new Thread(runnable, "crus-struct");
            thread.setDaemon(true);
            thread.setPriority(4);
            return thread;
        }) : null;
        int n = 0;
        try {
            string = System.getenv("CRUS_DECO_OFFLOAD");
            if (string != null) {
                n = Integer.parseInt(string.trim());
            }
        }
        catch (Throwable throwable) {
            n = 0;
        }
        DECO_OFFLOAD = Math.max(0, Math.min(4, n));
        n = 0;
        try {
            string = System.getenv("CRUS_DECO_Q");
            if (string != null) {
                n = Integer.parseInt(string.trim());
            }
        }
        catch (Throwable throwable) {
            n = 0;
        }
        DECO_Q = Math.max(0, Math.min(1, n));
        DECO_QUEUE = new ConcurrentLinkedQueue();
        Q_BROKEN = false;
        BATCH_CPU = new BatchCpuClock();
        FREEZE_CLIMATES = new ConcurrentHashMap<String, float[]>();
        for (n = 0; n < 6; ++n) {
            DecoDriver.DIRS[n] = Direction.from3DDataValue((int)n);
        }
        LOG = Logger.getLogger("CrusstyGen");
        OPS_BUF = new ThreadLocal();
        DROP_BUF = new ThreadLocal();
        RUNS_BUF = new ThreadLocal();
        PER_RUN_BUF = new ThreadLocal();
        META_BUF = new ThreadLocal();
        S1_SUBBATCH = !"0".equals(System.getenv("CRUS_S1_SUBBATCH"));
        S1_BATCH_BROKEN = false;
        DELEGATE_HOLDER = new ConcurrentHashMap();
        DELEGATE_MISSING = ConcurrentHashMap.newKeySet();
        CACHE_MODE = DecoDriver.cacheModeEnv();
        DECO_CACHE = new ConcurrentHashMap();
        SKIP_RING = DecoDriver.skipRing();
        FIRST_LOGGED = false;
        FLAGS_SENT = false;
        STRUCT_NAMES = Map.of();
        BIOME_CAPS = new IdentityHashMap();
        SURVIVE_HIST_ON = System.getenv("CRUS_SURVIVE_HIST") != null;
        try {
            F_STORAGE = PalettedContainer.Data.class.getDeclaredField("storage");
            F_STORAGE.setAccessible(true);
            F_PALETTE = PalettedContainer.Data.class.getDeclaredField("palette");
            F_PALETTE.setAccessible(true);
            F_BIOMES = LevelChunkSection.class.getDeclaredField("biomes");
            F_BIOMES.setAccessible(true);
        }
        catch (Throwable throwable) {
            throw new ExceptionInInitializerError(throwable);
        }
        STATE_META = new ConcurrentHashMap();
        STATE_FULL = new ConcurrentHashMap();
        RANGE_BUF = ThreadLocal.withInitial(() -> ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN));
        Unsafe unsafe = null;
        long l = 0L;
        long l2 = 0L;
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            unsafe = (Unsafe)field.get(null);
            l = unsafe.arrayBaseOffset(long[].class);
            l2 = unsafe.arrayBaseOffset(byte[].class);
        }
        catch (Throwable throwable) {
            unsafe = null;
        }
        U = unsafe;
        L_BASE = l;
        B_BASE = l2;
        SNAP_BUF = ThreadLocal.withInitial(() -> ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN));
    }

    private record FfCtx(ChunkDependencies deps, StaticCache2D<?> cache, int depSize) {
        static FfCtx of(WorldGenRegion worldGenRegion) {
            DecoDriver.ffInit();
            if (FF_F_STEP == null || FF_F_CACHE == null) {
                return null;
            }
            try {
                ChunkStep chunkStep = (ChunkStep)FF_F_STEP.get(worldGenRegion);
                ChunkDependencies chunkDependencies = chunkStep.directDependencies();
                StaticCache2D staticCache2D = (StaticCache2D)FF_F_CACHE.get(worldGenRegion);
                return new FfCtx(chunkDependencies, staticCache2D, chunkDependencies.size());
            }
            catch (Throwable throwable) {
                return null;
            }
        }
    }

    private static final class CachedDeco {
        final ArrayList<Object> timeline = new ArrayList();
        volatile int opsTotal;

        private CachedDeco() {
        }
    }

    private static final class DelegRec {
        final String name;
        final int step;
        final int gid;

        DelegRec(String string, int n, int n2) {
            this.name = string;
            this.step = n;
            this.gid = n2;
        }
    }

    private static final class QJob {
        final DecoDriver driver;
        final WorldGenRegion reg;
        final LimitedRegion lim;
        final int cx;
        final int cz;
        final CachedDeco cache;
        final AtomicBoolean done = new AtomicBoolean(false);

        QJob(DecoDriver decoDriver, WorldGenRegion worldGenRegion, LimitedRegion limitedRegion, int n, int n2, CachedDeco cachedDeco) {
            this.driver = decoDriver;
            this.reg = worldGenRegion;
            this.lim = limitedRegion;
            this.cx = n;
            this.cz = n2;
            this.cache = cachedDeco;
        }
    }

    private static final class BatchCpuClock {
        private volatile ThreadMXBean bean;

        private BatchCpuClock() {
        }

        ThreadMXBean getBean() {
            ThreadMXBean threadMXBean = this.bean;
            if (threadMXBean == null) {
                threadMXBean = ManagementFactory.getThreadMXBean();
                if (threadMXBean.isThreadCpuTimeSupported()) {
                    threadMXBean.setThreadCpuTimeEnabled(true);
                }
                this.bean = threadMXBean;
            }
            return threadMXBean;
        }
    }

    private record StateMeta(int flags, String key) {
    }
}

