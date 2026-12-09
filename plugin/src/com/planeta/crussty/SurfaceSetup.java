package com.planeta.crussty;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.Holder.Reference;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;
import org.bukkit.World;

public final class SurfaceSetup {
   // cont-186: the 4th param is the world name — the biome climate table
   // (temperature / temperature_modifier per biome id) now resolves from TWO
   // sources: the world biome registry first (authoritative when complete),
   // then the datapack asset JSONs via CrusstyChunkGenerator.packBiomeTemps
   // (the world registry lacks the datapack biomes at boot — the noise1
   // "biome names unresolved: 95" — while the pack JSONs carry exactly the
   // same climate fields the registry would expose). A name resolved by
   // neither source still fails the handshake (fail-safe: vanilla surface
   // stays, parity untouched).
   public static void apply(long[] var0, World var1, String[] var2, String var3) throws Exception {
      Logger var3x = Logger.getLogger("CrusstyGen");
      var3x.info("surface handshake: " + var2.length + " states -> " + var0.length + " pool ctxs");
      short[] var4 = CrusstyChunkGenerator.extendPalette(var2, var0x -> {
         try {
            return resolveBlockState(var0x);
         } catch (Exception var2x) {
            throw new RuntimeException(var2x);
         }
      });
      if (var4 == null) {
         var3x.warning("surface handshake: extendPalette returned null (bulk palette unavailable)");
         throw new IllegalStateException("palette unavailable (bulk init failed)");
      } else {
         String[] var5 = ChunkGenNative.ctxBiomeNames(var0[0]);
         if (var5 != null && var5.length != 0) {
            Object var6 = var1.getClass().getMethod("getHandle").invoke(var1);
            Object var7 = var6.getClass().getMethod("registryAccess").invoke(var6);
            Object var8 = var7.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(var7, Registries.BIOME);
            Registry var9 = (Registry)var8;
            float[] var10 = new float[var5.length];
            boolean[] var11 = new boolean[var5.length];
            boolean[] var12r = new boolean[var5.length];
            int var12 = 0;

            for (int var13 = 0; var13 < var5.length; var13++) {
               Optional var14 = var9.get(Identifier.parse(var5[var13]));
               if (var14.isEmpty()) {
                  var12++;
               } else {
                  Biome var15 = (Biome)((Reference)var14.get()).value();
                  var10[var13] = var15.getBaseTemperature();
                  Field var16 = Biome.class.getDeclaredField("climateSettings");
                  var16.setAccessible(true);
                  Object var17 = var16.get(var15);
                  Field var18 = var17.getClass().getDeclaredField("temperatureModifier");
                  var18.setAccessible(true);
                  Object var19 = var18.get(var17);
                  var11[var13] = var19 != null && "FROZEN".equals(var19.toString());
                  var12r[var13] = true;
               }
            }

            int unresolvedAfterRegistry = var12;
            if (var12 > 0) {
               Map<String, float[]> pack = CrusstyChunkGenerator.packBiomeTemps(var3);
               int still = 0;
               if (pack != null) {
                  for (int i = 0; i < var5.length; i++) {
                     if (var12r[i]) {
                        continue;
                     }

                     float[] t = pack.get(var5[i]);
                     if (t != null) {
                        var10[i] = t[0];
                        var11[i] = t[1] != 0.0f;
                        var12r[i] = true;
                        var12--;
                     } else {
                        still++;
                     }
                  }
               } else {
                  still = var12;
               }

               var3x.info("surface handshake biome temps: registry=" + (var5.length - unresolvedAfterRegistry)
                  + " packFallback=" + (unresolvedAfterRegistry - still) + " unresolved=" + still);
               var12 = still;
            }

            if (var12 > 0) {
               throw new IllegalStateException("biome names unresolved: " + var12);
            } else {
               for (long var23 : var0) {
                  int var24 = ChunkGenNative.surfaceSetIds(var23, var4);
                  if (var24 != 0) {
                     throw new IllegalStateException("surfaceSetIds rc=" + var24);
                  }

                  var24 = ChunkGenNative.surfaceSetTemps(var23, var10, var11);
                  if (var24 != 0) {
                     throw new IllegalStateException("surfaceSetTemps rc=" + var24);
                  }
               }
            }
         } else {
            throw new IllegalStateException("no native biome names");
         }
      }
   }

   private static Object resolveBlockState(String var0) throws Exception {
      String var1 = var0;
      String var2 = null;
      int var3 = var0.indexOf(91);
      if (var3 >= 0) {
         var1 = var0.substring(0, var3);
         var2 = var0.substring(var3 + 1, var0.length() - 1);
      }

      DefaultedRegistry var4 = BuiltInRegistries.BLOCK;
      String var5 = var1;
      Block var6 = (Block)((java.util.Optional<?>)var4.getOptional(Identifier.parse(var1))).orElseThrow(() -> new IllegalStateException("block not found: " + var5));
      BlockState var7 = var6.defaultBlockState();
      if (var2 != null && !var2.isEmpty()) {
         BlockState var8 = var7;
         StateDefinition var9 = var6.getStateDefinition();

         for (String var13 : var2.split(",")) {
            int var14 = var13.indexOf(61);
            if (var14 <= 0) {
               throw new IllegalStateException("bad prop " + var13 + " in " + var0);
            }

            String var15 = var13.substring(0, var14);
            String var16 = var13.substring(var14 + 1);
            Property var17 = var9.getProperty(var15);
            if (var17 == null) {
               throw new IllegalStateException("no prop " + var15 + " on " + var1);
            }

            BlockState var18 = setProp(var8, var17, var16);
            if (var18 == null) {
               throw new IllegalStateException("no value " + var16 + " for prop " + var15 + " on " + var1);
            }

            var8 = var18;
         }

         var7 = var8;
      }

      return var7;
   }

   private static BlockState setProp(BlockState var0, Property var1, String var2) {
      for (Object var4 : var1.getPossibleValues()) {
         Comparable var5 = (Comparable)var4;
         if (var1.getName(var5).equals(var2)) {
            return (BlockState)var0.setValue(var1, var5);
         }
      }

      return null;
   }
}
