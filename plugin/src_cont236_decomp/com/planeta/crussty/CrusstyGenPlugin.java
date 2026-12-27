/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.World
 *  org.bukkit.World$Environment
 *  org.bukkit.command.Command
 *  org.bukkit.command.CommandExecutor
 *  org.bukkit.command.CommandSender
 *  org.bukkit.command.PluginCommand
 *  org.bukkit.event.EventHandler
 *  org.bukkit.event.Listener
 *  org.bukkit.event.world.WorldLoadEvent
 *  org.bukkit.generator.ChunkGenerator
 *  org.bukkit.plugin.Plugin
 *  org.bukkit.plugin.java.JavaPlugin
 */
package com.planeta.crussty;

import com.planeta.crussty.CarverStats;
import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.CrusstyChunkGenerator;
import com.planeta.crussty.DecoStats;
import com.planeta.crussty.GenStats;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import java.util.Scanner;
import java.util.TreeMap;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class CrusstyGenPlugin
extends JavaPlugin {
    private final ChunkGenerator generator = new CrusstyChunkGenerator();
    private static volatile String CPU_LINE;

    public ChunkGenerator getDefaultWorldGenerator(String string, String string2) {
        this.getLogger().info("providing CrusstyChunkGenerator for world '" + string + "'");
        return this.generator;
    }

    public void onEnable() {
        Class<?> clazz;
        Object object;
        PluginCommand pluginCommand = this.getCommand("crusgenstats");
        if (pluginCommand != null) {
            pluginCommand.setExecutor((CommandExecutor)this);
        }
        try {
            object = Class.forName("com.planeta.crussty.DecoDriver");
            clazz = ((Class)object).getMethod("bootInit", new Class[0]).invoke(null, new Object[0]);
            this.getLogger().info("[decocache] " + String.valueOf(clazz));
        }
        catch (Throwable throwable) {
            this.getLogger().info("[decocache] bootInit skipped: " + String.valueOf(throwable));
        }
        try {
            object = System.getenv("CRUS_TSNAP_MODE");
            if (object != null && !((String)object).isEmpty()) {
                Object object2;
                clazz = Class.forName("com.planeta.crussty.TerrainSnapCache");
                int n = ((String)object).equals("record") ? 1 : (((String)object).equals("serve") ? 2 : 0);
                clazz.getMethod("setMode", Integer.TYPE).invoke(null, n);
                if (n == 2) {
                    object2 = clazz.getMethod("swapPyramid", new Class[0]).invoke(null, new Object[0]);
                    this.getLogger().info("[tsnap] serve boot: pyramid swapped=" + String.valueOf(object2));
                }
                if ((object2 = System.getenv("CRUS_TSNAP_FILE")) != null && !((String)object2).isEmpty()) {
                    Object object3 = clazz.getMethod("load", String.class).invoke(null, object2);
                    this.getLogger().info("[tsnap] " + String.valueOf(object3));
                }
                this.getLogger().info("[tsnap] boot mode=" + (String)object);
            }
        }
        catch (Throwable throwable) {
            this.getLogger().info("[tsnap] boot skipped: " + String.valueOf(throwable));
        }
        this.getServer().getPluginManager().registerEvents(this.listener(), (Plugin)this);
        this.getLogger().info("CrusstyGen enabled \u2014 generator: CrusstyChunkGenerator (noise stage takeover)");
        int n = Runtime.getRuntime().availableProcessors();
        if (n >= 4) {
            this.getLogger().warning("chunk-system hint: Paper auto worker-threads can be 1 on <=3 physical cores; pin worker-threads: " + n + " in config/paper-global.yml for parallel gen (measured -9.3ms/ch e2e on 4 vCPU, CI 41588638543)");
        }
    }

    private Listener listener() {
        return new Listener(this){
            final /* synthetic */ CrusstyGenPlugin this$0;
            {
                CrusstyGenPlugin crusstyGenPlugin2 = crusstyGenPlugin;
                Objects.requireNonNull(crusstyGenPlugin2);
                this.this$0 = crusstyGenPlugin2;
                Objects.requireNonNull(this.this$0);
            }

            @EventHandler
            public void onWorldLoad(WorldLoadEvent worldLoadEvent) {
                CrusstyChunkGenerator.onWorldLoad(worldLoadEvent.getWorld());
                if (worldLoadEvent.getWorld().getEnvironment() == World.Environment.NORMAL) {
                    try {
                        Class.forName("com.planeta.crussty.RingsWarmup").getMethod("warm", World.class).invoke(null, worldLoadEvent.getWorld());
                    }
                    catch (Throwable throwable) {
                        // empty catch block
                    }
                }
            }
        };
    }

    public void onDisable() {
        CrusstyChunkGenerator.freeAll();
        this.getLogger().info("CrusstyGen disabled \u2014 native ctx freed");
    }

    /*
     * WARNING - void declaration
     */
    public boolean onCommand(CommandSender commandSender, Command command, String string, String[] stringArray) {
        if (command.getName().equals("crusdelegdump")) {
            try {
                Class<?> clazz = Class.forName("com.planeta.crussty.DelegDump");
                clazz.getMethod("dump", World.class, CommandSender.class, String[].class).invoke(null, this.getServer().getWorlds().get(0), commandSender, stringArray);
            }
            catch (Throwable throwable) {
                commandSender.sendMessage("[CrusstyGen] crusdelegdump failed: " + String.valueOf(throwable));
            }
            return true;
        }
        if (command.getName().equals("crussyncgen")) {
            if (stringArray.length < 3) {
                commandSender.sendMessage("usage: /crussyncgen <cx> <cz> <n>");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n2 = Integer.parseInt(stringArray[1]);
                int n3 = Integer.parseInt(stringArray[2]);
                Class<?> clazz = Class.forName("com.planeta.crussty.SyncGen");
                String string2 = (String)clazz.getMethod("gen", World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE).invoke(null, this.getServer().getWorlds().get(0), n, n2, n3);
                commandSender.sendMessage("[CrusstyGen] " + string2);
            }
            catch (Throwable throwable) {
                Throwable throwable2;
                for (throwable2 = throwable; throwable2.getCause() != null && throwable2.getCause() != throwable2; throwable2 = throwable2.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] syncgen failed: " + String.valueOf(throwable2));
            }
            return true;
        }
        if (command.getName().equals("crusprewarm")) {
            if (stringArray.length < 3) {
                commandSender.sendMessage("usage: /crusprewarm <cx> <cz> <n> [timeoutMs]");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n4 = Integer.parseInt(stringArray[1]);
                int n5 = Integer.parseInt(stringArray[2]);
                long l = stringArray.length >= 4 ? Long.parseLong(stringArray[3]) : 30000L;
                Class<?> clazz = Class.forName("com.planeta.crussty.CrusstyChunkGenerator");
                String string3 = (String)clazz.getMethod("directPrewarmAsync", String.class, Integer.TYPE, Integer.TYPE, Integer.TYPE, Long.TYPE).invoke(null, ((World)this.getServer().getWorlds().get(0)).getName(), n, n4, n5, l);
                commandSender.sendMessage("[CrusstyGen] " + string3);
            }
            catch (Throwable throwable) {
                Throwable throwable3;
                for (throwable3 = throwable; throwable3.getCause() != null && throwable3.getCause() != throwable3; throwable3 = throwable3.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] prewarm failed: " + String.valueOf(throwable3));
            }
            return true;
        }
        if (command.getName().equals("crussyncwaves2")) {
            if (stringArray.length < 3) {
                commandSender.sendMessage("usage: /crussyncwaves2 <cx> <cz> <n>");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n6 = Integer.parseInt(stringArray[1]);
                int n7 = Integer.parseInt(stringArray[2]);
                Class<?> clazz = Class.forName("com.planeta.crussty.SyncGen");
                String string4 = (String)clazz.getMethod("waves2", World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE).invoke(null, this.getServer().getWorlds().get(0), n, n6, n7);
                commandSender.sendMessage("[CrusstyGen] " + string4);
            }
            catch (Throwable throwable) {
                Throwable throwable4;
                for (throwable4 = throwable; throwable4.getCause() != null && throwable4.getCause() != throwable4; throwable4 = throwable4.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] waves2 failed: " + String.valueOf(throwable4));
            }
            return true;
        }
        if (command.getName().equals("crusnapshot")) {
            if (stringArray.length < 1) {
                commandSender.sendMessage("usage: /crusnapshot save <path> | load <path> | stat");
                return true;
            }
            try {
                Class<?> clazz = Class.forName("com.planeta.crussty.TerrainSnapCache");
                if (stringArray[0].equals("stat")) {
                    commandSender.sendMessage("[CrusstyGen] " + String.valueOf(clazz.getMethod("stat", new Class[0]).invoke(null, new Object[0])));
                } else if ((stringArray[0].equals("save") || stringArray[0].equals("load")) && stringArray.length >= 2) {
                    String string5 = (String)clazz.getMethod(stringArray[0], String.class).invoke(null, stringArray[1]);
                    commandSender.sendMessage("[CrusstyGen] " + string5);
                } else {
                    commandSender.sendMessage("usage: /crusnapshot save <path> | load <path> | stat");
                }
            }
            catch (Throwable throwable) {
                commandSender.sendMessage("[CrusstyGen] crusnapshot failed: " + String.valueOf(throwable));
            }
            return true;
        }
        if (command.getName().equals("crussyncwaves")) {
            if (stringArray.length < 3) {
                commandSender.sendMessage("usage: /crussyncwaves <cx> <cz> <n>");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n8 = Integer.parseInt(stringArray[1]);
                int n9 = Integer.parseInt(stringArray[2]);
                Class<?> clazz = Class.forName("com.planeta.crussty.SyncGen");
                String string6 = (String)clazz.getMethod("waves", World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE).invoke(null, this.getServer().getWorlds().get(0), n, n8, n9);
                commandSender.sendMessage("[CrusstyGen] " + string6);
            }
            catch (Throwable throwable) {
                Throwable throwable5;
                for (throwable5 = throwable; throwable5.getCause() != null && throwable5.getCause() != throwable5; throwable5 = throwable5.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] syncwaves failed: " + String.valueOf(throwable5));
            }
            return true;
        }
        if (command.getName().equals("crussyncwarm")) {
            if (stringArray.length < 3) {
                commandSender.sendMessage("usage: /crussyncwarm <cx> <cz> <n>");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n10 = Integer.parseInt(stringArray[1]);
                int n11 = Integer.parseInt(stringArray[2]);
                Class<?> clazz = Class.forName("com.planeta.crussty.SyncGen");
                String string7 = (String)clazz.getMethod("warm", World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE).invoke(null, this.getServer().getWorlds().get(0), n, n10, n11);
                commandSender.sendMessage("[CrusstyGen] " + string7);
            }
            catch (Throwable throwable) {
                Throwable throwable6;
                for (throwable6 = throwable; throwable6.getCause() != null && throwable6.getCause() != throwable6; throwable6 = throwable6.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] syncwarm failed: " + String.valueOf(throwable6));
            }
            return true;
        }
        if (command.getName().equals("crusschedarm")) {
            if (stringArray.length < 3) {
                commandSender.sendMessage("usage: /crusschedarm <cx> <cz> <n>");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n12 = Integer.parseInt(stringArray[1]);
                int n13 = Integer.parseInt(stringArray[2]);
                Class<?> clazz = Class.forName("com.planeta.crussty.CoverStage");
                clazz.getMethod("directArm", JavaPlugin.class, World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE).invoke(null, new Object[]{this, this.getServer().getWorlds().get(0), n, n12, n13});
                commandSender.sendMessage("[CrusstyGen] schedarm burst submitted");
            }
            catch (Throwable throwable) {
                Throwable throwable7;
                for (throwable7 = throwable; throwable7.getCause() != null && throwable7.getCause() != throwable7; throwable7 = throwable7.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] schedarm failed: " + String.valueOf(throwable7));
            }
            return true;
        }
        if (command.getName().equals("crusschedarmstat")) {
            try {
                Class<?> clazz = Class.forName("com.planeta.crussty.CoverStage");
                String string8 = (String)clazz.getMethod("schedStat", new Class[0]).invoke(null, new Object[0]);
                commandSender.sendMessage("[CrusstyGen] " + string8);
            }
            catch (Throwable throwable) {
                commandSender.sendMessage("[CrusstyGen] schedarmstat failed: " + String.valueOf(throwable));
            }
            return true;
        }
        if (command.getName().equals("crusholderstat")) {
            if (stringArray.length < 2) {
                commandSender.sendMessage("usage: /crusholderstat <cx> <cz>");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n14 = Integer.parseInt(stringArray[1]);
                World world = (World)this.getServer().getWorlds().get(0);
                Object object = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
                Object object2 = object.getClass().getMethod("moonrise$getChunkTaskScheduler", new Class[0]).invoke(object, new Object[0]);
                Field field = object2.getClass().getDeclaredField("chunkHolderManager");
                field.setAccessible(true);
                Object object3 = field.get(object2);
                Object object4 = object3.getClass().getMethod("getChunkHolder", Integer.TYPE, Integer.TYPE).invoke(object3, n, n14);
                if (object4 == null) {
                    commandSender.sendMessage("[CrusstyGen] holder " + n + "," + n14 + ": NULL (no regionizer entry)");
                } else {
                    Object object5 = object4.getClass().getMethod("getCurrentGenStatus", new Class[0]).invoke(object4, new Object[0]);
                    Object object6 = object4.getClass().getMethod("getTicketLevel", new Class[0]).invoke(object4, new Object[0]);
                    Object object7 = object4.getClass().getMethod("hasGenerationTask", new Class[0]).invoke(object4, new Object[0]);
                    Object object8 = object4.getClass().getMethod("getChunkStatus", new Class[0]).invoke(object4, new Object[0]);
                    commandSender.sendMessage("[CrusstyGen] holder " + n + "," + n14 + ": genStatus=" + String.valueOf(object5) + " fullStatus=" + String.valueOf(object8) + " ticketLevel=" + String.valueOf(object6) + " genTask=" + String.valueOf(object7));
                }
            }
            catch (Throwable throwable) {
                Throwable throwable8;
                for (throwable8 = throwable; throwable8.getCause() != null && throwable8.getCause() != throwable8; throwable8 = throwable8.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] holderstat failed: " + String.valueOf(throwable8));
            }
            return true;
        }
        if (command.getName().equals("crusdumpchunk")) {
            if (stringArray.length < 2) {
                commandSender.sendMessage("usage: /crusdumpchunk <cx> <cz>");
                return true;
            }
            try {
                Object object;
                Object object9;
                int n = Integer.parseInt(stringArray[0]);
                int n15 = Integer.parseInt(stringArray[1]);
                World world = (World)this.getServer().getWorlds().get(0);
                Object object10 = world.getClass().getMethod("getHandle", new Class[0]).invoke((Object)world, new Object[0]);
                Object object11 = object10.getClass().getMethod("getChunk", Integer.TYPE, Integer.TYPE).invoke(object10, n, n15);
                if (object11 == null) {
                    commandSender.sendMessage("dumpchunk: chunk not loaded");
                    return true;
                }
                Object[] objectArray = (Object[])object11.getClass().getMethod("getSections", new Class[0]).invoke(object11, new Object[0]);
                Method method = null;
                Method method2 = null;
                Object var13_108 = null;
                for (Method method3 : objectArray.getClass().getComponentType().getMethods()) {
                    if (method3.getName().equals("hasOnlyAir") && method3.getParameterCount() == 0) {
                        method = method3;
                        continue;
                    }
                    if (!method3.getName().equals("getBlockState") || method3.getParameterCount() != 3) continue;
                    method2 = method3;
                }
                for (Method method3 : Object.class.getMethods()) {
                }
                TreeMap treeMap = new TreeMap();
                for (int i = 0; i < objectArray.length; ++i) {
                    Object object12 = objectArray[i];
                    boolean bl = (Boolean)method.invoke(object12, new Object[0]);
                    if (bl) continue;
                    for (int j = 0; j < 16; ++j) {
                        for (int k = 0; k < 16; ++k) {
                            for (int i2 = 0; i2 < 16; ++i2) {
                                object9 = method2.invoke(object12, i2, j, k);
                                if (object9 == null) continue;
                                object = String.valueOf(object9);
                                treeMap.merge(object, 1L, Long::sum);
                            }
                        }
                    }
                }
                StringBuilder stringBuilder = new StringBuilder("dumpchunk[").append(n).append(',').append(n15).append("] ");
                int n16 = 0;
                for (Map.Entry entry : treeMap.entrySet()) {
                    if (n16++ >= 24) break;
                    stringBuilder.append((String)entry.getKey()).append('=').append(entry.getValue()).append(' ');
                }
                long l = treeMap.values().stream().mapToLong(Long::longValue).sum();
                stringBuilder.append("TOTAL=").append(l).append(" KINDS=").append(treeMap.size());
                try {
                    void var27_139;
                    Class<?> clazz = Class.forName("net.minecraft.core.BlockPos");
                    Constructor<?> constructor = clazz.getConstructor(Integer.TYPE, Integer.TYPE, Integer.TYPE);
                    object9 = object10.getClass().getMethod("registryAccess", new Class[0]).invoke(object10, new Object[0]);
                    object = object9.getClass().getMethod("lookupOrThrow", Object.class).invoke(object9, "minecraft:biome");
                    Method method4 = object.getClass().getMethod("getKey", Object.class);
                    Method method5 = null;
                    Method[] object13 = object10.getClass().getMethods();
                    int nArray = object13.length;
                    boolean bl = false;
                    while (var27_139 < nArray) {
                        Method method3 = object13[var27_139];
                        if (method3.getName().equals("getBiome") && method3.getParameterCount() == 1 && method3.getParameterTypes()[0] == clazz) {
                            method5 = method3;
                            break;
                        }
                        ++var27_139;
                    }
                    int[][] nArrayArray = new int[][]{{8, 8}, {2, 2}, {14, 14}, {8, 0}, {0, 8}};
                    int[] nArray2 = new int[]{100, -16};
                    stringBuilder.append(" biomes=");
                    for (int[] nArray3 : nArrayArray) {
                        for (int n2 : nArray2) {
                            Object obj = constructor.newInstance(n << 4 | nArray3[0], n2, n15 << 4 | nArray3[1]);
                            Object object2 = method5.invoke(object10, obj);
                            Object object3 = object2.getClass().getMethod("value", new Class[0]).invoke(object2, new Object[0]);
                            Object object4 = method4.invoke(object, object3);
                            stringBuilder.append(object4).append(' ');
                        }
                    }
                }
                catch (Throwable throwable) {
                    stringBuilder.append(" biomes-ERR ").append(throwable);
                }
                commandSender.sendMessage(stringBuilder.toString());
            }
            catch (Throwable throwable) {
                Throwable throwable9;
                for (throwable9 = throwable; throwable9.getCause() != null && throwable9.getCause() != throwable9; throwable9 = throwable9.getCause()) {
                }
                commandSender.sendMessage("dumpchunk failed: " + String.valueOf(throwable9));
            }
            return true;
        }
        if (command.getName().equals("crusdecocache")) {
            try {
                Class<?> clazz = Class.forName("com.planeta.crussty.DecoDriver");
                String string9 = stringArray == null ? null : String.join((CharSequence)" ", stringArray);
                String string10 = (String)clazz.getMethod("cacheControl", String.class).invoke(null, string9);
                commandSender.sendMessage("[CrusstyGen] decocache " + string10);
            }
            catch (Throwable throwable) {
                Throwable throwable10;
                for (throwable10 = throwable; throwable10.getCause() != null && throwable10.getCause() != throwable10; throwable10 = throwable10.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] decocache failed: " + String.valueOf(throwable10));
            }
            return true;
        }
        if (command.getName().equals("crusprewarmstat")) {
            try {
                Class<?> clazz = Class.forName("com.planeta.crussty.CrusstyChunkGenerator");
                String string11 = (String)clazz.getMethod("directPrewarmStat", String.class).invoke(null, ((World)this.getServer().getWorlds().get(0)).getName());
                commandSender.sendMessage("[CrusstyGen] prewarmstat " + string11);
            }
            catch (Throwable throwable) {
                Throwable throwable11;
                for (throwable11 = throwable; throwable11.getCause() != null && throwable11.getCause() != throwable11; throwable11 = throwable11.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] prewarmstat failed: " + String.valueOf(throwable11));
            }
            return true;
        }
        if (command.getName().equals("cruscover")) {
            if (stringArray.length < 3) {
                commandSender.sendMessage("usage: /cruscover <cx> <cz> <n>");
                return true;
            }
            try {
                int n = Integer.parseInt(stringArray[0]);
                int n18 = Integer.parseInt(stringArray[1]);
                int n19 = Integer.parseInt(stringArray[2]);
                boolean bl = stringArray.length >= 4 && stringArray[3].equalsIgnoreCase("sync");
                Class<?> clazz = Class.forName("com.planeta.crussty.CoverStage");
                if (bl) {
                    clazz.getMethod("onWindowArmed", JavaPlugin.class, World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE, Boolean.TYPE).invoke(null, new Object[]{this, this.getServer().getWorlds().get(0), n, n18, n19, true});
                } else {
                    clazz.getMethod("onWindowArmed", JavaPlugin.class, World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE).invoke(null, new Object[]{this, this.getServer().getWorlds().get(0), n, n18, n19});
                }
                String string12 = (String)clazz.getMethod("statsLine", new Class[0]).invoke(null, new Object[0]);
                commandSender.sendMessage("[CrusstyGen] cruscover: " + string12);
            }
            catch (Throwable throwable) {
                Throwable throwable12;
                for (throwable12 = throwable; throwable12.getCause() != null && throwable12.getCause() != throwable12; throwable12 = throwable12.getCause()) {
                }
                commandSender.sendMessage("[CrusstyGen] cruscover failed: " + String.valueOf(throwable12));
            }
            return true;
        }
        if (command.getName().equals("crusgenstats")) {
            if (stringArray.length >= 1 && stringArray[0].equalsIgnoreCase("reset")) {
                GenStats.reset();
                DecoStats.reset();
                CarverStats.reset();
                try {
                    ChunkGenNative.fill263ProfReset();
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
                try {
                    ChunkGenNative.resetJniProf();
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
                try {
                    Class.forName("com.planeta.crussty.CoverStage").getMethod("reset", new Class[0]).invoke(null, new Object[0]);
                }
                catch (Throwable throwable) {
                    // empty catch block
                }
                commandSender.sendMessage("[CrusstyGen] stats window reset");
                return true;
            }
            if (stringArray.length >= 4 && stringArray[0].equalsIgnoreCase("window")) {
                try {
                    int n = Integer.parseInt(stringArray[1]);
                    int n20 = Integer.parseInt(stringArray[2]);
                    int n21 = Integer.parseInt(stringArray[3]);
                    GenStats.window(n, n20, n21);
                    try {
                        ChunkGenNative.fill263ProfReset();
                    }
                    catch (Throwable throwable) {
                        // empty catch block
                    }
                    commandSender.sendMessage("[CrusstyGen] window armed [" + n + ".." + (n + n21) + "," + n20 + ".." + (n20 + n21) + "]");
                    try {
                        Class.forName("com.planeta.crussty.CoverStage").getMethod("onWindowArmed", JavaPlugin.class, World.class, Integer.TYPE, Integer.TYPE, Integer.TYPE).invoke(null, new Object[]{this, this.getServer().getWorlds().get(0), n, n20, n21});
                    }
                    catch (Throwable throwable) {}
                }
                catch (NumberFormatException numberFormatException) {
                    commandSender.sendMessage("[CrusstyGen] window: bad coords");
                }
                return true;
            }
            if (stringArray.length >= 1 && stringArray[0].equalsIgnoreCase("wincount")) {
                commandSender.sendMessage("window_inside=" + GenStats.winInside() + " window_deco_inside=" + GenStats.winDecoInside());
                return true;
            }
            if (stringArray.length >= 1 && stringArray[0].equalsIgnoreCase("winhist")) {
                commandSender.sendMessage(GenStats.winHistLine());
                return true;
            }
            StringBuilder stringBuilder = new StringBuilder(CrusstyGenPlugin.cpuLine()).append(" | ").append(CarverStats.snapshot()).append(" | [CrusstyGen] native noise stage: ").append(GenStats.snapshot()).append(" | [CrusstyGen] honest window: ").append(GenStats.windowSnapshot());
            try {
                stringBuilder.append(" | [CrusstyGen] native deco stage: ").append(DecoStats.snapshot()).append(DecoStats.delegateNames()).append(DecoStats.surviveHist()).append(DecoStats.hTyHist());
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            try {
                stringBuilder.append(" | [CrusstyGen] fill263 prof: ").append(ChunkGenNative.fill263Prof());
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            try {
                stringBuilder.append(" | [CrusstyGen] ").append(ChunkGenNative.profStatsGlobal());
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            try {
                stringBuilder.append(" | [CrusstyGen] ").append((String)Class.forName("com.planeta.crussty.LightDivert").getMethod("statsLine", new Class[0]).invoke(null, new Object[0]));
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            try {
                stringBuilder.append(" | [CrusstyGen] ").append((String)Class.forName("com.planeta.crussty.CoverStage").getMethod("statsLine", new Class[0]).invoke(null, new Object[0]));
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            commandSender.sendMessage(stringBuilder.toString());
            return true;
        }
        return false;
    }

    private static String cpuLine() {
        Object object = CPU_LINE;
        if (object != null) {
            return object;
        }
        String string = "unknown";
        String string2 = "";
        try (Scanner scanner = new Scanner(new File("/proc/cpuinfo"));){
            scanner.useDelimiter("\n");
            while (scanner.hasNext()) {
                int n;
                String string3 = scanner.next();
                if (string3.startsWith("model name") && string.equals("unknown") && (n = string3.indexOf(58)) >= 0) {
                    string = string3.substring(n + 1).trim();
                }
                if (!string3.startsWith("flags") || !string2.isEmpty() || (n = string3.indexOf(58)) < 0) continue;
                string2 = string3.substring(n + 1);
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        boolean bl = string2.contains(" avx2");
        boolean bl2 = string2.contains(" avx512f");
        CPU_LINE = object = "[CrusstyGen] [cpu] " + string + " cores=" + Runtime.getRuntime().availableProcessors() + " avx2=" + bl + " avx512f=" + bl2;
        return object;
    }
}

