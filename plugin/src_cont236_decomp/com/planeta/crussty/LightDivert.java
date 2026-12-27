/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.world.level.chunk.ChunkAccess
 *  net.minecraft.world.level.chunk.ProtoChunk
 *  net.minecraft.world.level.chunk.status.ChunkStatus
 *  org.bukkit.World
 *  org.bukkit.craftbukkit.generator.CraftLimitedRegion
 *  org.bukkit.generator.BlockPopulator
 *  org.bukkit.generator.LimitedRegion
 *  org.bukkit.generator.WorldInfo
 */
package com.planeta.crussty;

import java.util.ArrayList;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.World;
import org.bukkit.craftbukkit.generator.CraftLimitedRegion;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;

public final class LightDivert
extends BlockPopulator {
    public static final String ENV = "CRUS_LIGHT_DIVERT";
    private static final AtomicLong DIVERTED = new AtomicLong();
    private static final AtomicLong SKIPPED_STATUS = new AtomicLong();
    private static final AtomicLong FAILED = new AtomicLong();
    private static volatile String firstFail = null;
    private static volatile String firstStatus = null;

    private LightDivert() {
    }

    public static void setup(World world) {
        ArrayList arrayList = new ArrayList(world.getPopulators());
        world.getPopulators().clear();
        world.getPopulators().addAll(arrayList);
        world.getPopulators().add(new LightDivert());
        Logger.getLogger("CrusstyGen").info("[CrusstyGen] light divert active \u2014 ChunkLightTask cheap branch forced (kill-switch: unset CRUS_LIGHT_DIVERT)");
    }

    public static boolean enabled() {
        return "1".equals(System.getenv(ENV));
    }

    public void populate(WorldInfo worldInfo, Random random, int n, int n2, LimitedRegion limitedRegion) {
        block6: {
            try {
                ChunkAccess chunkAccess = ((CraftLimitedRegion)limitedRegion).getHandle().getChunk(n, n2);
                if (chunkAccess instanceof ProtoChunk) {
                    ProtoChunk protoChunk = (ProtoChunk)chunkAccess;
                    chunkAccess = protoChunk.getPersistedStatus();
                    if (firstStatus == null) {
                        firstStatus = String.valueOf(chunkAccess);
                    }
                    if (!chunkAccess.isOrAfter(ChunkStatus.LIGHT)) {
                        protoChunk.setLightCorrect(true);
                        protoChunk.setPersistedStatus(ChunkStatus.LIGHT);
                        DIVERTED.incrementAndGet();
                    } else {
                        SKIPPED_STATUS.incrementAndGet();
                    }
                }
            }
            catch (Throwable throwable) {
                if (FAILED.incrementAndGet() != 1L) break block6;
                firstFail = throwable.toString();
            }
        }
    }

    public static String statsLine() {
        StringBuilder stringBuilder = new StringBuilder("[lightdivert");
        if (!LightDivert.enabled()) {
            stringBuilder.append(" off (env not set)");
        }
        stringBuilder.append(" diverted=").append(DIVERTED.get()).append(" skipped_status=").append(SKIPPED_STATUS.get()).append(" fail=").append(FAILED.get());
        if (firstStatus != null) {
            stringBuilder.append(" first_status=").append(firstStatus);
        }
        if (firstFail != null) {
            stringBuilder.append(" first=").append(firstFail);
        }
        return stringBuilder.append(']').toString();
    }
}

