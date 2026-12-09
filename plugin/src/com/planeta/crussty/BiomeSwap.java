package com.planeta.crussty;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.logging.Logger;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.bukkit.World;
import sun.misc.Unsafe;

public final class BiomeSwap {
   public static void apply(World var0, CrusstyChunkGenerator.CrusstyFiller var1, String[] var2, int var3, int var4, long var5) throws Exception {
      Object var7 = var0.getClass().getMethod("getHandle").invoke(var0);
      Object var8 = var7.getClass().getMethod("getChunkSource").invoke(var7);
      Object var9 = var8.getClass().getMethod("getGenerator").invoke(var8);
      // cont-186: the chunk BIOMES step (ChunkGenerator.doCreateBiomes) reads
      // the biomeSource field of the generator OBJECT the chunk system sees —
      // under the bukkit.yml pin that is the CustomChunkGenerator wrapper,
      // whose field is the base-ChunkGenerator shadow (distinct from the
      // NoiseBasedChunkGenerator's own field). The nt2 leg proved it: the
      // delegate-only patch left [biome_fill n=0] and the features diverged
      // (24723 vs 26797). BOTH fields must land the grid source: the
      // delegate's (the structure state + the delegate's own terrain paths
      // read it via getBiomeSource()) and the wrapper's shadow (doCreateBiomes).
      Object varWrapper = var9;
      // cont-184: with the bukkit.yml generator registration the world's
      // generator = Paper's CustomChunkGenerator wrapper; its getBiomeSource()
      // delegates to the NMS delegate — the swap must land on the DELEGATE's
      // biomeSource field (the structure state reads it via getBiomeSource()),
      // not on the wrapper's inherited shadow field. Same unwrap as
      // CrusstyChunkGenerator.resolveSeaLevel.
      for (int varUnwrap = 0; varUnwrap < 4; varUnwrap++) {
         if (var9.getClass().getSimpleName().equals("NoiseBasedChunkGenerator")) {
            break;
         }
         try {
            Object varDel = var9.getClass().getMethod("getDelegate").invoke(var9);
            if (varDel == null) {
               break;
            }
            var9 = varDel;
         } catch (NoSuchMethodException varNoDel) {
            break;
         }
      }
      Field var10 = null;

      for (Class var11 = var9.getClass(); var11 != null && var10 == null; var11 = var11.getSuperclass()) {
         for (Field var15 : var11.getDeclaredFields()) {
            if (var15.getName().equals("biomeSource") && !Modifier.isStatic(var15.getModifiers())) {
               var15.setAccessible(true);
               var10 = var15;
               break;
            }
         }
      }

      if (var10 == null) {
         throw new IllegalStateException("generator.biomeSource field not found");
      } else {
         Object var27 = var10.get(var9);
         if (var27 != null && !var27.getClass().getSimpleName().contains("MultiNoise")) {
            throw new IllegalStateException("biomeSource is " + var27.getClass().getSimpleName() + " — not swapping");
         } else {
            Object var28 = var7.getClass().getMethod("registryAccess").invoke(var7);
            Object var29 = var28.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(var28, Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST);
            Registry var30 = (Registry)var29;
            Holder var31 = (Holder)((java.util.Optional<?>)var30.get(Identifier.withDefaultNamespace("overworld")))
               .orElseThrow(() -> new IllegalStateException("overworld multi_noise parameter list not registered"));
            Object var16 = MultiNoiseBiomeSource.createFromPreset(var31);
            if ("1".equals(System.getenv("CRUS_BIOME_GRID")) && var2 != null && var2.length > 0 && var3 > 0 && var1 != null) {
               NativeBiomeSource var17 = NativeBiomeSource.create((MultiNoiseBiomeSource)var16, var1, var2, var3, var4, var5, var7);
               if (var17 != null) {
                  var16 = var17;
                  Logger.getLogger("CrusstyGen").info("world: grid-backed native biome source active (" + var2.length + " biomes, sections=" + var3 + ")");
               }
            }

            var10.set(var9, var16);
            // cont-186: the wrapper's own shadow field — the chunk BIOMES
            // step (doCreateBiomes) reads THIS one under the pin. Without it
            // the grid source never sees a query ([biome_fill n=0] in nt2).
            if (varWrapper != null && varWrapper != var9) {
               Field varWrapField = null;
               for (Class varWc = varWrapper.getClass(); varWc != null && varWrapField == null; varWc = varWc.getSuperclass()) {
                  for (Field varWf : varWc.getDeclaredFields()) {
                     if (varWf.getName().equals("biomeSource") && !java.lang.reflect.Modifier.isStatic(varWf.getModifiers())) {
                        varWf.setAccessible(true);
                        varWrapField = varWf;
                        break;
                     }
                  }
               }

               if (varWrapField != null) {
                  if (varWrapField.get(varWrapper) != var16) {
                     varWrapField.set(varWrapper, var16);
                     Logger.getLogger("CrusstyGen").info("world: wrapper biomeSource shadow patched to native grid source");
                  }
               } else {
                  Logger.getLogger("CrusstyGen").warning("world: wrapper biomeSource shadow field not found (chunk biomes stay on the wrapper source)");
               }
            }
            if ("1".equals(System.getenv("CRUS_STRUCT_RESWAP"))) {
               try {
                  Object var32 = null;

                  for (Field var21 : var8.getClass().getDeclaredFields()) {
                     if (var21.getType().getSimpleName().equals("ChunkMap")) {
                        var21.setAccessible(true);
                        var32 = var21.get(var8);
                        break;
                     }
                  }

                  if (var32 != null) {
                     Field var33 = null;

                     for (Field var22 : var32.getClass().getDeclaredFields()) {
                        if (var22.getType().getSimpleName().equals("ChunkGeneratorStructureState")) {
                           var33 = var22;
                           break;
                        }
                     }

                     if (var33 != null) {
                        var33.setAccessible(true);
                        Object var35 = var33.get(var32);
                        if (var35 != null) {
                           Field var37 = null;

                           for (Field var24 : var35.getClass().getDeclaredFields()) {
                              if (var24.getName().equals("biomeSource")) {
                                 var37 = var24;
                                 break;
                              }
                           }

                           if (var37 != null) {
                              var37.setAccessible(true);
                              Object var40 = var37.get(var35);
                              if (var40 != var16) {
                                 Field var42 = Unsafe.class.getDeclaredField("theUnsafe");
                                 var42.setAccessible(true);
                                 Unsafe var43 = (Unsafe)var42.get(null);
                                 long var44 = var43.objectFieldOffset(var37);
                                 var43.putObject(var35, var44, var16);
                                 Logger.getLogger("CrusstyGen").info("world: structure-state biomeSource refreshed to native grid source");
                              }
                           }
                        }
                     }
                  }
               } catch (Throwable var26) {
                  Logger.getLogger("CrusstyGen").warning("world: structure-state reswap failed (vanilla source stays): " + var26);
               }
            }
         }
      }
   }

   private BiomeSwap() {
   }
}
