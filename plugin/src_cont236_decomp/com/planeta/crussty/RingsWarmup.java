/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.core.Registry
 *  net.minecraft.core.registries.Registries
 *  net.minecraft.resources.ResourceKey
 *  net.minecraft.world.level.chunk.ChunkGeneratorStructureState
 *  net.minecraft.world.level.levelgen.structure.StructureSet
 *  net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement
 *  org.bukkit.World
 */
package com.planeta.crussty;

import java.lang.reflect.Field;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Method;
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

    public static void warm(World world) {
        try {
            Object object;
            GenericDeclaration genericDeclaration;
            Object object2 = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
            Object object3 = object2.getClass().getMethod("getChunkSource", new Class[0]).invoke(object2, new Object[0]);
            Object object4 = null;
            block2: for (genericDeclaration = object3.getClass(); genericDeclaration != null && object4 == null; genericDeclaration = genericDeclaration.getSuperclass()) {
                object = genericDeclaration.getDeclaredFields();
                int n = ((Field[])object).length;
                for (int i = 0; i < n; ++i) {
                    Object object5 = object[i];
                    if (!((Field)object5).getType().getSimpleName().equals("ChunkMap")) continue;
                    ((Field)object5).setAccessible(true);
                    object4 = ((Field)object5).get(object3);
                    continue block2;
                }
            }
            if (object4 == null) {
                LOG.warning("[rings-warmup] ChunkMap field not found (skipped)");
                return;
            }
            genericDeclaration = null;
            block4: for (object = object4.getClass(); object != null && genericDeclaration == null; object = ((Class)object).getSuperclass()) {
                for (Method method : ((Class)object).getDeclaredMethods()) {
                    if (!method.getReturnType().getSimpleName().equals("ChunkGeneratorStructureState") || method.getParameterCount() != 0) continue;
                    method.setAccessible(true);
                    genericDeclaration = method;
                    continue block4;
                }
            }
            if (genericDeclaration == null) {
                LOG.warning("[rings-warmup] generatorState accessor not found (skipped)");
                return;
            }
            object = (ChunkGeneratorStructureState)((Method)genericDeclaration).invoke(object4, new Object[0]);
            Object object6 = object2.getClass().getMethod("registryAccess", new Class[0]).invoke(object2, new Object[0]);
            Registry registry = (Registry)object6.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(object6, Registries.STRUCTURE_SET);
            long l = System.nanoTime();
            int n = 0;
            for (StructureSet structureSet : registry.stream().toList()) {
                Object object7;
                if (structureSet == null || !((object7 = structureSet.placement()) instanceof ConcentricRingsStructurePlacement)) continue;
                ConcentricRingsStructurePlacement concentricRingsStructurePlacement = (ConcentricRingsStructurePlacement)object7;
                n += (object7 = object.getRingPositionsFor(concentricRingsStructurePlacement)) == null ? 0 : object7.size();
            }
            LOG.info("[rings-warmup] " + world.getName() + ": " + n + " ring positions precomputed in " + String.format("%.1f", (double)(System.nanoTime() - l) / 1000000.0) + " ms");
        }
        catch (Throwable throwable) {
            Throwable throwable2;
            for (throwable2 = throwable; throwable2.getCause() != null && throwable2.getCause() != throwable2; throwable2 = throwable2.getCause()) {
            }
            LOG.warning("[rings-warmup] failed (vanilla lazy timing stays): " + String.valueOf(throwable2));
        }
    }
}

