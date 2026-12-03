package com.planeta.crussty;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.logging.Logger;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import org.bukkit.World;

public final class RingsWarmup {
   private static final Logger LOG = Logger.getLogger("CrusstyGen");

   private RingsWarmup() {
   }

   public static void warm(World var0) {
      try {
         Object var1 = var0.getClass().getMethod("getHandle").invoke(var0);
         Object var16 = var1.getClass().getMethod("getChunkSource").invoke(var1);
         Object var3 = null;

         for (Class var4 = var16.getClass(); var4 != null && var3 == null; var4 = var4.getSuperclass()) {
            for (Field var8 : var4.getDeclaredFields()) {
               if (var8.getType().getSimpleName().equals("ChunkMap")) {
                  var8.setAccessible(true);
                  var3 = var8.get(var16);
                  break;
               }
            }
         }

         if (var3 == null) {
            LOG.warning("[rings-warmup] ChunkMap field not found (skipped)");
            return;
         }

         Method var17 = null;

         for (Class var18 = var3.getClass(); var18 != null && var17 == null; var18 = var18.getSuperclass()) {
            for (Method var9 : var18.getDeclaredMethods()) {
               if (var9.getReturnType().getSimpleName().equals("ChunkGeneratorStructureState") && var9.getParameterCount() == 0) {
                  var9.setAccessible(true);
                  var17 = var9;
                  break;
               }
            }
         }

         if (var17 == null) {
            LOG.warning("[rings-warmup] generatorState accessor not found (skipped)");
            return;
         }

         ChunkGeneratorStructureState var19 = (ChunkGeneratorStructureState)var17.invoke(var3);
         Object var21 = var1.getClass().getMethod("registryAccess").invoke(var1);
         Registry var23 = (Registry)var21.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(var21, Registries.STRUCTURE_SET);
         long var25 = System.nanoTime();
         int var10 = 0;

         for (StructureSet var12 : (List<StructureSet>)var23.stream().toList()) {
            if (var12 != null && var12.placement() instanceof ConcentricRingsStructurePlacement var13) {
               List<?> var26 = (List<?>)var19.getRingPositionsFor(var13);
               var10 += var26 == null ? 0 : var26.size();
            }
         }

         LOG.info(
            "[rings-warmup] "
               + var0.getName()
               + ": "
               + var10
               + " ring positions precomputed in "
               + String.format("%.1f", (System.nanoTime() - var25) / 1000000.0)
               + " ms"
         );
      } catch (Throwable var15) {
         Throwable var2 = var15;

         while (var2.getCause() != null && var2.getCause() != var2) {
            var2 = var2.getCause();
         }

         LOG.warning("[rings-warmup] failed (vanilla lazy timing stays): " + var2);
      }
   }
}
