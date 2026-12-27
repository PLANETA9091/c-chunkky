/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.core.DefaultedRegistry
 *  net.minecraft.core.Holder$Reference
 *  net.minecraft.core.Registry
 *  net.minecraft.core.registries.BuiltInRegistries
 *  net.minecraft.core.registries.Registries
 *  net.minecraft.resources.Identifier
 *  net.minecraft.resources.ResourceKey
 *  net.minecraft.world.level.biome.Biome
 *  net.minecraft.world.level.block.Block
 *  net.minecraft.world.level.block.state.BlockState
 *  net.minecraft.world.level.block.state.StateDefinition
 *  net.minecraft.world.level.block.state.properties.Property
 *  org.bukkit.World
 */
package com.planeta.crussty;

import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.CrusstyChunkGenerator;
import java.lang.reflect.Field;
import java.util.Optional;
import java.util.logging.Logger;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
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
    public static void apply(long[] lArray, World world, String[] stringArray, String string2) throws Exception {
        Logger logger = Logger.getLogger("CrusstyGen");
        logger.info("surface handshake: " + stringArray.length + " states -> " + lArray.length + " pool ctxs");
        short[] sArray = CrusstyChunkGenerator.extendPalette(stringArray, string -> {
            try {
                return SurfaceSetup.resolveBlockState(string);
            }
            catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        });
        if (sArray == null) {
            logger.warning("surface handshake: extendPalette returned null (bulk palette unavailable)");
            throw new IllegalStateException("palette unavailable (bulk init failed)");
        }
        String[] stringArray2 = ChunkGenNative.ctxBiomeNames(lArray[0]);
        if (stringArray2 != null && stringArray2.length != 0) {
            Object object;
            Object object2;
            int n;
            Object object3 = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
            Object object4 = object3.getClass().getMethod("registryAccess", new Class[0]).invoke(object3, new Object[0]);
            Object object5 = object4.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(object4, Registries.BIOME);
            Registry registry = (Registry)object5;
            float[] fArray = new float[stringArray2.length];
            boolean[] blArray = new boolean[stringArray2.length];
            boolean[] blArray2 = new boolean[stringArray2.length];
            int n2 = 0;
            for (n = 0; n < stringArray2.length; ++n) {
                object2 = registry.get(Identifier.parse((String)stringArray2[n]));
                if (((Optional)object2).isEmpty()) {
                    ++n2;
                    continue;
                }
                Biome biome = (Biome)((Holder.Reference)((Optional)object2).get()).value();
                fArray[n] = biome.getBaseTemperature();
                Field field = Biome.class.getDeclaredField("climateSettings");
                field.setAccessible(true);
                object = field.get(biome);
                Field field2 = object.getClass().getDeclaredField("temperatureModifier");
                field2.setAccessible(true);
                Object object6 = field2.get(object);
                blArray[n] = object6 != null && "FROZEN".equals(object6.toString());
                blArray2[n] = true;
            }
            n = n2;
            if (n2 > 0) {
                object2 = CrusstyChunkGenerator.packBiomeTemps(string2);
                int n3 = 0;
                if (object2 != null) {
                    for (int i = 0; i < stringArray2.length; ++i) {
                        if (blArray2[i]) continue;
                        object = (float[])object2.get(stringArray2[i]);
                        if (object != null) {
                            fArray[i] = (float)object[0];
                            blArray[i] = object[1] != 0.0f;
                            blArray2[i] = true;
                            --n2;
                            continue;
                        }
                        ++n3;
                    }
                } else {
                    n3 = n2;
                }
                logger.info("surface handshake biome temps: registry=" + (stringArray2.length - n) + " packFallback=" + (n - n3) + " unresolved=" + n3);
                n2 = n3;
            }
            if (n2 > 0) {
                throw new IllegalStateException("biome names unresolved: " + n2);
            }
            for (Object object7 : (Object)lArray) {
                int n4 = ChunkGenNative.surfaceSetIds((long)object7, sArray);
                if (n4 != 0) {
                    throw new IllegalStateException("surfaceSetIds rc=" + n4);
                }
                n4 = ChunkGenNative.surfaceSetTemps((long)object7, fArray, blArray);
                if (n4 == 0) continue;
                throw new IllegalStateException("surfaceSetTemps rc=" + n4);
            }
        } else {
            throw new IllegalStateException("no native biome names");
        }
    }

    private static Object resolveBlockState(String string) throws Exception {
        String string2 = string;
        String string3 = null;
        int n = string.indexOf(91);
        if (n >= 0) {
            string2 = string.substring(0, n);
            string3 = string.substring(n + 1, string.length() - 1);
        }
        DefaultedRegistry defaultedRegistry = BuiltInRegistries.BLOCK;
        String string4 = string2;
        Block block = (Block)defaultedRegistry.getOptional(Identifier.parse((String)string2)).orElseThrow(() -> new IllegalStateException("block not found: " + string4));
        BlockState blockState = block.defaultBlockState();
        if (string3 != null && !string3.isEmpty()) {
            BlockState blockState2 = blockState;
            StateDefinition stateDefinition = block.getStateDefinition();
            for (String string5 : string3.split(",")) {
                int n2 = string5.indexOf(61);
                if (n2 <= 0) {
                    throw new IllegalStateException("bad prop " + string5 + " in " + string);
                }
                String string6 = string5.substring(0, n2);
                String string7 = string5.substring(n2 + 1);
                Property property = stateDefinition.getProperty(string6);
                if (property == null) {
                    throw new IllegalStateException("no prop " + string6 + " on " + string2);
                }
                BlockState blockState3 = SurfaceSetup.setProp(blockState2, property, string7);
                if (blockState3 == null) {
                    throw new IllegalStateException("no value " + string7 + " for prop " + string6 + " on " + string2);
                }
                blockState2 = blockState3;
            }
            blockState = blockState2;
        }
        return blockState;
    }

    private static BlockState setProp(BlockState blockState, Property property, String string) {
        for (Object e : property.getPossibleValues()) {
            Comparable comparable = (Comparable)e;
            if (!property.getName(comparable).equals(string)) continue;
            return (BlockState)blockState.setValue(property, comparable);
        }
        return null;
    }
}

