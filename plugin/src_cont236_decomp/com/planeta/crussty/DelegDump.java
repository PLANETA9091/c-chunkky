/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.core.Holder
 *  net.minecraft.core.Holder$Reference
 *  net.minecraft.core.Registry
 *  net.minecraft.core.registries.Registries
 *  net.minecraft.resources.Identifier
 *  net.minecraft.server.level.ServerLevel
 *  net.minecraft.world.level.levelgen.feature.Feature
 *  net.minecraft.world.level.levelgen.placement.PlacedFeature
 *  net.minecraft.world.level.levelgen.placement.PlacementModifier
 *  org.bukkit.World
 *  org.bukkit.command.CommandSender
 */
package com.planeta.crussty;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import org.bukkit.World;
import org.bukkit.command.CommandSender;

public final class DelegDump {
    private static final String[] DEFAULTS = new String[]{"terralith:savanna/dripstone", "minecraft:patch_grass_forest", "minecraft:cave_vines"};

    private DelegDump() {
    }

    public static void dump(World world, CommandSender commandSender, String[] stringArray) {
        String[] stringArray2 = stringArray == null || stringArray.length == 0 ? DEFAULTS : stringArray;
        try {
            Object object = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
            Registry registry = ((ServerLevel)object).registryAccess().lookupOrThrow(Registries.PLACED_FEATURE);
            for (String string : stringArray2) {
                try {
                    Optional optional = registry.get(Identifier.parse((String)string));
                    if (optional.isEmpty()) {
                        commandSender.sendMessage("[deleg] " + string + " : MISSING in placed-feature registry");
                        continue;
                    }
                    PlacedFeature placedFeature = (PlacedFeature)((Holder.Reference)optional.get()).value();
                    commandSender.sendMessage("[deleg] " + string + " placed=" + placedFeature.getClass().getName());
                    List<PlacementModifier> list = DelegDump.placedModifiers(placedFeature);
                    int n = 0;
                    for (PlacementModifier placementModifier : list) {
                        commandSender.sendMessage("[deleg]   placement[" + n++ + "] = " + DelegDump.modifierString(placementModifier));
                    }
                    for (Field field : PlacedFeature.class.getDeclaredFields()) {
                        Holder holder;
                        if (!Holder.class.isAssignableFrom(field.getType())) continue;
                        field.setAccessible(true);
                        Object object2 = field.get(placedFeature);
                        if (!(object2 instanceof Holder) || !((holder = (Holder)object2).value() instanceof Feature)) continue;
                        Feature feature = (Feature)holder.value();
                        commandSender.sendMessage("[deleg]   feature=" + feature.getClass().getName());
                        DelegDump.dumpConfig(commandSender, feature, "     ");
                    }
                }
                catch (Throwable throwable) {
                    commandSender.sendMessage("[deleg] " + string + " FAILED: " + String.valueOf(throwable));
                }
            }
        }
        catch (Throwable throwable) {
            commandSender.sendMessage("[CrusstyGen] crusdelegdump failed: " + String.valueOf(throwable));
        }
    }

    static List<PlacementModifier> placedModifiers(PlacedFeature placedFeature) {
        try {
            Field field = PlacedFeature.class.getDeclaredField("placement");
            field.setAccessible(true);
            List list = (List)field.get(placedFeature);
            return list;
        }
        catch (Throwable throwable) {
            for (Field field : PlacedFeature.class.getDeclaredFields()) {
                if (!List.class.isAssignableFrom(field.getType())) continue;
                try {
                    List list;
                    field.setAccessible(true);
                    Object object = field.get(placedFeature);
                    if (!(object instanceof List) || (list = (List)object).isEmpty() || !(list.get(0) instanceof PlacementModifier)) continue;
                    List list2 = (List)object;
                    return list2;
                }
                catch (Throwable throwable2) {
                    // empty catch block
                }
            }
            throw new RuntimeException("placement field: " + String.valueOf(throwable));
        }
    }

    static String modifierString(PlacementModifier placementModifier) {
        Object object = String.valueOf(placementModifier);
        if (((String)object).length() > 400) {
            object = ((String)object).substring(0, 400) + "...";
        }
        return object;
    }

    static void dumpConfig(CommandSender commandSender, Object object, String string) {
        Class<?> clazz;
        if (object == null) {
            return;
        }
        for (Class<?> clazz2 = clazz = object.getClass(); clazz2 != null && clazz2 != Object.class; clazz2 = clazz2.getSuperclass()) {
            boolean bl = false;
            for (Field field : clazz2.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    Object object2 = field.get(object);
                    Object object3 = String.valueOf(object2);
                    if (((String)object3).length() > 300) {
                        object3 = ((String)object3).substring(0, 300) + "...";
                    }
                    commandSender.sendMessage("[deleg] " + string + (clazz2 == clazz ? "" : "super.") + field.getName() + " = " + (String)object3);
                    bl = true;
                }
                catch (Throwable throwable) {
                    commandSender.sendMessage("[deleg] " + string + field.getName() + " FAILED: " + String.valueOf(throwable));
                }
            }
            if (!bl || clazz2 != clazz) continue;
            commandSender.sendMessage("[deleg] " + string + "-- record " + clazz.getName());
        }
    }
}

