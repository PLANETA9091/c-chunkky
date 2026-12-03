package com.planeta.crussty;

import java.util.ArrayList;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.World;
import org.bukkit.craftbukkit.generator.CraftLimitedRegion;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;

public final class LightDivert extends BlockPopulator {
   public static final String ENV = "CRUS_LIGHT_DIVERT";
   private static final AtomicLong DIVERTED = new AtomicLong();
   private static final AtomicLong SKIPPED_STATUS = new AtomicLong();
   private static final AtomicLong FAILED = new AtomicLong();
   private static volatile String firstFail = null;
   private static volatile String firstStatus = null;

   private LightDivert() {
   }

   public static void setup(World var0) {
      ArrayList var1 = new ArrayList(var0.getPopulators());
      var0.getPopulators().clear();
      var0.getPopulators().addAll(var1);
      var0.getPopulators().add(new LightDivert());
      Logger.getLogger("CrusstyGen").info("[CrusstyGen] light divert active — ChunkLightTask cheap branch forced (kill-switch: unset CRUS_LIGHT_DIVERT)");
   }

   public static boolean enabled() {
      return "1".equals(System.getenv("CRUS_LIGHT_DIVERT"));
   }

   public void populate(WorldInfo var1, Random var2, int var3, int var4, LimitedRegion var5) {
      try {
         if (((CraftLimitedRegion)var5).getHandle().getChunk(var3, var4) instanceof ProtoChunk var7) {
            ChunkStatus var8 = var7.getPersistedStatus();
            if (firstStatus == null) {
               firstStatus = String.valueOf(var8);
            }

            if (!var8.isOrAfter(ChunkStatus.LIGHT)) {
               var7.setLightCorrect(true);
               var7.setPersistedStatus(ChunkStatus.LIGHT);
               DIVERTED.incrementAndGet();
            } else {
               SKIPPED_STATUS.incrementAndGet();
            }
         }
      } catch (Throwable var9) {
         if (FAILED.incrementAndGet() == 1L) {
            firstFail = var9.toString();
         }
      }
   }

   public static String statsLine() {
      StringBuilder var0 = new StringBuilder("[lightdivert");
      if (!enabled()) {
         var0.append(" off (env not set)");
      }

      var0.append(" diverted=").append(DIVERTED.get()).append(" skipped_status=").append(SKIPPED_STATUS.get()).append(" fail=").append(FAILED.get());
      if (firstStatus != null) {
         var0.append(" first_status=").append(firstStatus);
      }

      if (firstFail != null) {
         var0.append(" first=").append(firstFail);
      }

      return var0.append(']').toString();
   }
}
