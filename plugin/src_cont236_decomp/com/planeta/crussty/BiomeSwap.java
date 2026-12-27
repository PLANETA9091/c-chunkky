/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.core.Holder
 *  net.minecraft.core.Registry
 *  net.minecraft.core.registries.Registries
 *  net.minecraft.resources.Identifier
 *  net.minecraft.resources.ResourceKey
 *  net.minecraft.world.level.biome.MultiNoiseBiomeSource
 *  org.bukkit.World
 */
package com.planeta.crussty;

import com.planeta.crussty.CrusstyChunkGenerator;
import com.planeta.crussty.NativeBiomeSource;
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
    /*
     * WARNING - void declaration
     */
    public static void apply(World world, CrusstyChunkGenerator.CrusstyFiller crusstyFiller, String[] stringArray, int n, int n2, long l) throws Exception {
        Field field8;
        int n3;
        Object object;
        Object object2;
        Field field32;
        Object object3;
        Object object4;
        Object object5 = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
        Object object6 = object5.getClass().getMethod("getChunkSource", new Class[0]).invoke(object5, new Object[0]);
        Object object7 = object4 = object6.getClass().getMethod("getGenerator", new Class[0]).invoke(object6, new Object[0]);
        for (int i = 0; i < 4 && !object4.getClass().getSimpleName().equals("NoiseBasedChunkGenerator"); ++i) {
            try {
                object3 = object4.getClass().getMethod("getDelegate", new Class[0]).invoke(object4, new Object[0]);
                if (object3 == null) break;
                object4 = object3;
                continue;
            }
            catch (NoSuchMethodException noSuchMethodException) {
                break;
            }
        }
        Field field2 = null;
        block5: for (object3 = object4.getClass(); object3 != null && field2 == null; object3 = ((Class)object3).getSuperclass()) {
            for (Field field32 : ((Class)object3).getDeclaredFields()) {
                if (!field32.getName().equals("biomeSource") || Modifier.isStatic(field32.getModifiers())) continue;
                field32.setAccessible(true);
                field2 = field32;
                continue block5;
            }
        }
        if (field2 == null) {
            throw new IllegalStateException("generator.biomeSource field not found");
        }
        object3 = field2.get(object4);
        if (object3 != null && !object3.getClass().getSimpleName().contains("MultiNoise")) {
            throw new IllegalStateException("biomeSource is " + object3.getClass().getSimpleName() + " \u2014 not swapping");
        }
        Object object8 = object5.getClass().getMethod("registryAccess", new Class[0]).invoke(object5, new Object[0]);
        Object object9 = object8.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(object8, Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST);
        Registry registry = (Registry)object9;
        field32 = (Holder)registry.get(Identifier.withDefaultNamespace((String)"overworld")).orElseThrow(() -> new IllegalStateException("overworld multi_noise parameter list not registered"));
        Object object10 = MultiNoiseBiomeSource.createFromPreset((Holder)field32);
        if ("1".equals(System.getenv("CRUS_BIOME_GRID")) && stringArray != null && stringArray.length > 0 && n > 0 && crusstyFiller != null && (object2 = NativeBiomeSource.create(object10, crusstyFiller, stringArray, n, n2, l, object5)) != null) {
            object10 = object2;
            Logger.getLogger("CrusstyGen").info("world: grid-backed native biome source active (" + stringArray.length + " biomes, sections=" + n + ")");
        }
        field2.set(object4, object10);
        if (object7 != null && object7 != object4) {
            object2 = null;
            block7: for (object = object7.getClass(); object != null && object2 == null; object = ((Class)object).getSuperclass()) {
                Field[] fieldArray = ((Class)object).getDeclaredFields();
                n3 = fieldArray.length;
                for (int i = 0; i < n3; ++i) {
                    field8 = fieldArray[i];
                    if (!field8.getName().equals("biomeSource") || Modifier.isStatic(field8.getModifiers())) continue;
                    field8.setAccessible(true);
                    object2 = field8;
                    continue block7;
                }
            }
            if (object2 != null) {
                if (((Field)object2).get(object7) != object10) {
                    ((Field)object2).set(object7, object10);
                    Logger.getLogger("CrusstyGen").info("world: wrapper biomeSource shadow patched to native grid source");
                }
            } else {
                Logger.getLogger("CrusstyGen").warning("world: wrapper biomeSource shadow field not found (chunk biomes stay on the wrapper source)");
            }
        }
        if ("1".equals(System.getenv("CRUS_STRUCT_RESWAP"))) {
            try {
                object2 = null;
                for (Field field5 : object6.getClass().getDeclaredFields()) {
                    if (!field5.getType().getSimpleName().equals("ChunkMap")) continue;
                    field5.setAccessible(true);
                    object2 = field5.get(object6);
                    break;
                }
                if (object2 != null) {
                    void object12;
                    object = null;
                    Object object11 = ((Object)object2).getClass().getDeclaredFields();
                    n3 = ((Field[])object11).length;
                    boolean bl = false;
                    while (object12 < n3) {
                        field8 = object11[object12];
                        if (field8.getType().getSimpleName().equals("ChunkGeneratorStructureState")) {
                            object = field8;
                            break;
                        }
                        ++object12;
                    }
                    if (object != null) {
                        ((Field)object).setAccessible(true);
                        object11 = ((Field)object).get(object2);
                        if (object11 != null) {
                            Field field6 = null;
                            for (Field field : object11.getClass().getDeclaredFields()) {
                                if (!field.getName().equals("biomeSource")) continue;
                                field6 = field;
                                break;
                            }
                            if (field6 != null) {
                                field6.setAccessible(true);
                                Object object13 = field6.get(object11);
                                if (object13 != object10) {
                                    Field field = Unsafe.class.getDeclaredField("theUnsafe");
                                    field.setAccessible(true);
                                    Unsafe unsafe = (Unsafe)field.get(null);
                                    long l2 = unsafe.objectFieldOffset(field6);
                                    unsafe.putObject(object11, l2, object10);
                                    Logger.getLogger("CrusstyGen").info("world: structure-state biomeSource refreshed to native grid source");
                                }
                            }
                        }
                    }
                }
            }
            catch (Throwable throwable) {
                Logger.getLogger("CrusstyGen").warning("world: structure-state reswap failed (vanilla source stays): " + String.valueOf(throwable));
            }
        }
    }

    private BiomeSwap() {
    }
}

