package com.planeta.crussty;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.Scanner;
import java.util.Map;
import java.util.TreeMap;
import java.util.Map.Entry;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;

public final class CrusstyGenPlugin extends JavaPlugin {
   private final ChunkGenerator generator = new CrusstyChunkGenerator();
   private static volatile String CPU_LINE;

   public ChunkGenerator getDefaultWorldGenerator(String var1, String var2) {
      this.getLogger().info("providing CrusstyChunkGenerator for world '" + var1 + "'");
      return this.generator;
   }

   public void onEnable() {
      PluginCommand var1 = this.getCommand("crusgenstats");
      if (var1 != null) {
         var1.setExecutor(this);
      }

      try {
         Class var2 = Class.forName("com.planeta.crussty.DecoDriver");
         Object var3 = var2.getMethod("bootInit").invoke(null);
         this.getLogger().info("[decocache] " + var3);
      } catch (Throwable var8) {
         this.getLogger().info("[decocache] bootInit skipped: " + var8);
      }

      try {
         String var9 = System.getenv("CRUS_TSNAP_MODE");
         if (var9 != null && !var9.isEmpty()) {
            Class var11 = Class.forName("com.planeta.crussty.TerrainSnapCache");
            int var4 = var9.equals("record") ? 1 : (var9.equals("serve") ? 2 : 0);
            var11.getMethod("setMode", int.class).invoke(null, var4);
            if (var4 == 2) {
               Object var5 = var11.getMethod("swapPyramid").invoke(null);
               this.getLogger().info("[tsnap] serve boot: pyramid swapped=" + var5);
            }

            String var12 = System.getenv("CRUS_TSNAP_FILE");
            if (var12 != null && !var12.isEmpty()) {
               Object var6 = var11.getMethod("load", String.class).invoke(null, var12);
               this.getLogger().info("[tsnap] " + var6);
            }

            this.getLogger().info("[tsnap] boot mode=" + var9);
         }
      } catch (Throwable var7) {
         this.getLogger().info("[tsnap] boot skipped: " + var7);
      }

      this.getServer().getPluginManager().registerEvents(this.listener(), this);
      this.getLogger().info("CrusstyGen enabled — generator: CrusstyChunkGenerator (noise stage takeover)");
      int var10 = Runtime.getRuntime().availableProcessors();
      if (var10 >= 4) {
         this.getLogger()
            .warning(
               "chunk-system hint: Paper auto worker-threads can be 1 on <=3 physical cores; pin worker-threads: "
                  + var10
                  + " in config/paper-global.yml for parallel gen (measured -9.3ms/ch e2e on 4 vCPU, CI 41588638543)"
            );
      }
   }

   private Listener listener() {
      return new Listener() {
         {
            Objects.requireNonNull(CrusstyGenPlugin.this);
         }

         @EventHandler
         public void onWorldLoad(WorldLoadEvent var1) {
            CrusstyChunkGenerator.onWorldLoad(var1.getWorld());
            if (var1.getWorld().getEnvironment() == Environment.NORMAL) {
               try {
                  Class.forName("com.planeta.crussty.RingsWarmup").getMethod("warm", World.class).invoke(null, var1.getWorld());
               } catch (Throwable var3) {
               }
            }
         }
      };
   }

   public void onDisable() {
      CrusstyChunkGenerator.freeAll();
      this.getLogger().info("CrusstyGen disabled — native ctx freed");
   }

   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var2.getName().equals("crusdelegdump")) {
         try {
            Class varDD = Class.forName("com.planeta.crussty.DelegDump");
            varDD.getMethod("dump", World.class, CommandSender.class, String[].class)
               .invoke(null, this.getServer().getWorlds().get(0), var1, var4);
         } catch (Throwable varDDt) {
            var1.sendMessage("[CrusstyGen] crusdelegdump failed: " + varDDt);
         }
         return true;
      }
      if (var2.getName().equals("crussyncgen")) {
         if (var4.length < 3) {
            var1.sendMessage("usage: /crussyncgen <cx> <cz> <n>");
            return true;
         } else {
            try {
               int var75 = Integer.parseInt(var4[0]);
               int var97 = Integer.parseInt(var4[1]);
               int var106 = Integer.parseInt(var4[2]);
               Class var113 = Class.forName("com.planeta.crussty.SyncGen");
               String var118 = (String)var113.getMethod("gen", World.class, int.class, int.class, int.class)
                  .invoke(null, this.getServer().getWorlds().get(0), var75, var97, var106);
               var1.sendMessage("[CrusstyGen] " + var118);
            } catch (Throwable var51) {
               Throwable var96 = var51;

               while (var96.getCause() != null && var96.getCause() != var96) {
                  var96 = var96.getCause();
               }

               var1.sendMessage("[CrusstyGen] syncgen failed: " + var96);
            }

            return true;
         }
      } else if (var2.getName().equals("crusprewarm")) {
         if (var4.length < 3) {
            var1.sendMessage("usage: /crusprewarm <cx> <cz> <n> [timeoutMs]");
            return true;
         } else {
            try {
               int var74 = Integer.parseInt(var4[0]);
               int var95 = Integer.parseInt(var4[1]);
               int var105 = Integer.parseInt(var4[2]);
               long var112 = var4.length >= 4 ? Long.parseLong(var4[3]) : 30000L;
               Class var120 = Class.forName("com.planeta.crussty.CrusstyChunkGenerator");
               String var121 = (String)var120.getMethod("directPrewarmAsync", String.class, int.class, int.class, int.class, long.class)
                  .invoke(null, ((World)this.getServer().getWorlds().get(0)).getName(), var74, var95, var105, var112);
               var1.sendMessage("[CrusstyGen] " + var121);
            } catch (Throwable var52) {
               Throwable var94 = var52;

               while (var94.getCause() != null && var94.getCause() != var94) {
                  var94 = var94.getCause();
               }

               var1.sendMessage("[CrusstyGen] prewarm failed: " + var94);
            }

            return true;
         }
      } else if (var2.getName().equals("crussyncwaves2")) {
         if (var4.length < 3) {
            var1.sendMessage("usage: /crussyncwaves2 <cx> <cz> <n>");
            return true;
         } else {
            try {
               int var73 = Integer.parseInt(var4[0]);
               int var93 = Integer.parseInt(var4[1]);
               int var104 = Integer.parseInt(var4[2]);
               Class var111 = Class.forName("com.planeta.crussty.SyncGen");
               String var117 = (String)var111.getMethod("waves2", World.class, int.class, int.class, int.class)
                  .invoke(null, this.getServer().getWorlds().get(0), var73, var93, var104);
               var1.sendMessage("[CrusstyGen] " + var117);
            } catch (Throwable var53) {
               Throwable var92 = var53;

               while (var92.getCause() != null && var92.getCause() != var92) {
                  var92 = var92.getCause();
               }

               var1.sendMessage("[CrusstyGen] waves2 failed: " + var92);
            }

            return true;
         }
      } else if (var2.getName().equals("crusnapshot")) {
         if (var4.length < 1) {
            var1.sendMessage("usage: /crusnapshot save <path> | load <path> | stat");
            return true;
         } else {
            try {
               Class var72 = Class.forName("com.planeta.crussty.TerrainSnapCache");
               if (var4[0].equals("stat")) {
                  var1.sendMessage("[CrusstyGen] " + var72.getMethod("stat").invoke(null));
               } else if ((var4[0].equals("save") || var4[0].equals("load")) && var4.length >= 2) {
                  String var91 = (String)var72.getMethod(var4[0], String.class).invoke(null, var4[1]);
                  var1.sendMessage("[CrusstyGen] " + var91);
               } else {
                  var1.sendMessage("usage: /crusnapshot save <path> | load <path> | stat");
               }
            } catch (Throwable var54) {
               var1.sendMessage("[CrusstyGen] crusnapshot failed: " + var54);
            }

            return true;
         }
      } else if (var2.getName().equals("crussyncwaves")) {
         if (var4.length < 3) {
            var1.sendMessage("usage: /crussyncwaves <cx> <cz> <n>");
            return true;
         } else {
            try {
               int var71 = Integer.parseInt(var4[0]);
               int var90 = Integer.parseInt(var4[1]);
               int var103 = Integer.parseInt(var4[2]);
               Class var110 = Class.forName("com.planeta.crussty.SyncGen");
               String var116 = (String)var110.getMethod("waves", World.class, int.class, int.class, int.class)
                  .invoke(null, this.getServer().getWorlds().get(0), var71, var90, var103);
               var1.sendMessage("[CrusstyGen] " + var116);
            } catch (Throwable var55) {
               Throwable var89 = var55;

               while (var89.getCause() != null && var89.getCause() != var89) {
                  var89 = var89.getCause();
               }

               var1.sendMessage("[CrusstyGen] syncwaves failed: " + var89);
            }

            return true;
         }
      } else if (var2.getName().equals("crussyncwarm")) {
         if (var4.length < 3) {
            var1.sendMessage("usage: /crussyncwarm <cx> <cz> <n>");
            return true;
         } else {
            try {
               int var70 = Integer.parseInt(var4[0]);
               int var88 = Integer.parseInt(var4[1]);
               int var102 = Integer.parseInt(var4[2]);
               Class var109 = Class.forName("com.planeta.crussty.SyncGen");
               String var115 = (String)var109.getMethod("warm", World.class, int.class, int.class, int.class)
                  .invoke(null, this.getServer().getWorlds().get(0), var70, var88, var102);
               var1.sendMessage("[CrusstyGen] " + var115);
            } catch (Throwable var56) {
               Throwable var87 = var56;

               while (var87.getCause() != null && var87.getCause() != var87) {
                  var87 = var87.getCause();
               }

               var1.sendMessage("[CrusstyGen] syncwarm failed: " + var87);
            }

            return true;
         }
      } else if (var2.getName().equals("crusschedarm")) {
         if (var4.length < 3) {
            var1.sendMessage("usage: /crusschedarm <cx> <cz> <n>");
            return true;
         } else {
            try {
               int var69 = Integer.parseInt(var4[0]);
               int var86 = Integer.parseInt(var4[1]);
               int var101 = Integer.parseInt(var4[2]);
               Class var108 = Class.forName("com.planeta.crussty.CoverStage");
               var108.getMethod("directArm", JavaPlugin.class, World.class, int.class, int.class, int.class)
                  .invoke(null, this, this.getServer().getWorlds().get(0), var69, var86, var101);
               var1.sendMessage("[CrusstyGen] schedarm burst submitted");
            } catch (Throwable var57) {
               Throwable var85 = var57;

               while (var85.getCause() != null && var85.getCause() != var85) {
                  var85 = var85.getCause();
               }

               var1.sendMessage("[CrusstyGen] schedarm failed: " + var85);
            }

            return true;
         }
      } else if (var2.getName().equals("crusschedarmstat")) {
         try {
            Class var68 = Class.forName("com.planeta.crussty.CoverStage");
            String var84 = (String)var68.getMethod("schedStat").invoke(null);
            var1.sendMessage("[CrusstyGen] " + var84);
         } catch (Throwable var39) {
            var1.sendMessage("[CrusstyGen] schedarmstat failed: " + var39);
         }

         return true;
      } else if (var2.getName().equals("crusholderstat")) {
         // cont-168 diagnostic: raw moonrise NewChunkHolder state for one chunk
         // (does the margin staging actually land holders/tasks pre-arm?)
         if (var4.length < 2) {
            var1.sendMessage("usage: /crusholderstat <cx> <cz>");
            return true;
         } else {
            try {
               int hcx = Integer.parseInt(var4[0]);
               int hcz = Integer.parseInt(var4[1]);
               World hw = (World)this.getServer().getWorlds().get(0);
               Object hh = hw.getClass().getMethod("getHandle").invoke(hw);
               Object hs = hh.getClass().getMethod("moonrise$getChunkTaskScheduler").invoke(hh);
               java.lang.reflect.Field hf = hs.getClass().getDeclaredField("chunkHolderManager");
               hf.setAccessible(true);
               Object hm = hf.get(hs);
               Object ho = hm.getClass().getMethod("getChunkHolder", int.class, int.class).invoke(hm, hcx, hcz);
               if (ho == null) {
                  var1.sendMessage("[CrusstyGen] holder " + hcx + "," + hcz + ": NULL (no regionizer entry)");
               } else {
                  Object gst = ho.getClass().getMethod("getCurrentGenStatus").invoke(ho);
                  Object tlv = ho.getClass().getMethod("getTicketLevel").invoke(ho);
                  Object tgt = ho.getClass().getMethod("hasGenerationTask").invoke(ho);
                  Object fst = ho.getClass().getMethod("getChunkStatus").invoke(ho);
                  var1.sendMessage("[CrusstyGen] holder " + hcx + "," + hcz + ": genStatus=" + gst
                     + " fullStatus=" + fst + " ticketLevel=" + tlv + " genTask=" + tgt);
               }
            } catch (Throwable var47) {
               Throwable var48 = var47;
               while (var48.getCause() != null && var48.getCause() != var48) {
                  var48 = var48.getCause();
               }
               var1.sendMessage("[CrusstyGen] holderstat failed: " + var48);
            }

            return true;
         }
      } else if (var2.getName().equals("crusdumpchunk")) {
         if (var4.length < 2) {
            var1.sendMessage("usage: /crusdumpchunk <cx> <cz>");
            return true;
         } else {
            try {
               int var67 = Integer.parseInt(var4[0]);
               int var83 = Integer.parseInt(var4[1]);
               World var100 = (World)this.getServer().getWorlds().get(0);
               Object var107 = var100.getClass().getMethod("getHandle").invoke(var100);
               Object var114 = var107.getClass().getMethod("getChunk", int.class, int.class).invoke(var107, var67, var83);
               if (var114 == null) {
                  var1.sendMessage("dumpchunk: chunk not loaded");
                  return true;
               }

               Object[] var119 = (Object[])var114.getClass().getMethod("getSections").invoke(var114);
               Method var11 = null;
               Method var12 = null;
               Object var13 = null;

               for (Method var17 : var119.getClass().getComponentType().getMethods()) {
                  if (var17.getName().equals("hasOnlyAir") && var17.getParameterCount() == 0) {
                     var11 = var17;
                  } else if (var17.getName().equals("getBlockState") && var17.getParameterCount() == 3) {
                     var12 = var17;
                  }
               }

               for (Method var130 : Object.class.getMethods()) {
                  ;
               }

               TreeMap<String, Long> var123 = new TreeMap<>();

               for (int var125 = 0; var125 < var119.length; var125++) {
                  Object var128 = var119[var125];
                  boolean var131 = (Boolean)var11.invoke(var128);
                  if (!var131) {
                     for (int var18 = 0; var18 < 16; var18++) {
                        for (int var19 = 0; var19 < 16; var19++) {
                           for (int var20 = 0; var20 < 16; var20++) {
                              Object var21 = var12.invoke(var128, var20, var18, var19);
                              if (var21 != null) {
                                 String var22 = String.valueOf(var21);
                                 var123.merge(var22, 1L, Long::sum);
                              }
                           }
                        }
                     }
                  }
               }

               StringBuilder var126 = new StringBuilder("dumpchunk[").append(var67).append(',').append(var83).append("] ");
               int var129 = 0;

               for (Map.Entry<String, Long> var134 : var123.entrySet()) {
                  if (var129++ >= 24) {
                     break;
                  }

                  var126.append((String)var134.getKey()).append('=').append(var134.getValue()).append(' ');
               }

               long var133 = var123.values().stream().mapToLong(Long::longValue).sum();
               var126.append("TOTAL=").append(var133).append(" KINDS=").append(var123.size());

               try {
                  Class var135 = Class.forName("net.minecraft.core.BlockPos");
                  Constructor var136 = var135.getConstructor(int.class, int.class, int.class);
                  Object var137 = var107.getClass().getMethod("registryAccess").invoke(var107);
                  Object var138 = var137.getClass().getMethod("lookupOrThrow", Object.class).invoke(var137, "minecraft:biome");
                  Method var23 = var138.getClass().getMethod("getKey", Object.class);
                  Method var24 = null;

                  for (Method var28 : var107.getClass().getMethods()) {
                     if (var28.getName().equals("getBiome") && var28.getParameterCount() == 1 && var28.getParameterTypes()[0] == var135) {
                        var24 = var28;
                        break;
                     }
                  }

                  int[][] var139 = new int[][]{{8, 8}, {2, 2}, {14, 14}, {8, 0}, {0, 8}};
                  int[] var140 = new int[]{100, -16};
                  var126.append(" biomes=");

                  for (int[] var30 : var139) {
                     for (int var34 : var140) {
                        Object var35 = var136.newInstance(var67 << 4 | var30[0], var34, var83 << 4 | var30[1]);
                        Object var36 = var24.invoke(var107, var35);
                        Object var37 = var36.getClass().getMethod("value").invoke(var36);
                        Object var38 = var23.invoke(var138, var37);
                        var126.append(var38).append(' ');
                     }
                  }
               } catch (Throwable var58) {
                  var126.append(" biomes-ERR ").append(var58);
               }

               var1.sendMessage(var126.toString());
            } catch (Throwable var59) {
               Throwable var82 = var59;

               while (var82.getCause() != null && var82.getCause() != var82) {
                  var82 = var82.getCause();
               }

               var1.sendMessage("dumpchunk failed: " + var82);
            }

            return true;
         }
      } else if (var2.getName().equals("crusdecocache")) {
         try {
            Class var66 = Class.forName("com.planeta.crussty.DecoDriver");
            String var81 = var4 == null ? null : String.join(" ", var4);
            String var99 = (String)var66.getMethod("cacheControl", String.class).invoke(null, var81);
            var1.sendMessage("[CrusstyGen] decocache " + var99);
         } catch (Throwable var60) {
            Throwable var80 = var60;

            while (var80.getCause() != null && var80.getCause() != var80) {
               var80 = var80.getCause();
            }

            var1.sendMessage("[CrusstyGen] decocache failed: " + var80);
         }

         return true;
      } else if (var2.getName().equals("crusprewarmstat")) {
         try {
            Class var65 = Class.forName("com.planeta.crussty.CrusstyChunkGenerator");
            String var79 = (String)var65.getMethod("directPrewarmStat", String.class).invoke(null, ((World)this.getServer().getWorlds().get(0)).getName());
            var1.sendMessage("[CrusstyGen] prewarmstat " + var79);
         } catch (Throwable var61) {
            Throwable var78 = var61;

            while (var78.getCause() != null && var78.getCause() != var78) {
               var78 = var78.getCause();
            }

            var1.sendMessage("[CrusstyGen] prewarmstat failed: " + var78);
         }

         return true;
      } else if (var2.getName().equals("cruscover")) {
         if (var4.length < 3) {
            var1.sendMessage("usage: /cruscover <cx> <cz> <n>");
            return true;
         } else {
            try {
               int var64 = Integer.parseInt(var4[0]);
               int var77 = Integer.parseInt(var4[1]);
               int var98 = Integer.parseInt(var4[2]);
               boolean var8 = var4.length >= 4 && var4[3].equalsIgnoreCase("sync");
               Class var9 = Class.forName("com.planeta.crussty.CoverStage");
               if (var8) {
                  var9.getMethod("onWindowArmed", JavaPlugin.class, World.class, int.class, int.class, int.class, boolean.class)
                     .invoke(null, this, this.getServer().getWorlds().get(0), var64, var77, var98, true);
               } else {
                  var9.getMethod("onWindowArmed", JavaPlugin.class, World.class, int.class, int.class, int.class)
                     .invoke(null, this, this.getServer().getWorlds().get(0), var64, var77, var98);
               }

               String var10 = (String)var9.getMethod("statsLine").invoke(null);
               var1.sendMessage("[CrusstyGen] cruscover: " + var10);
            } catch (Throwable var62) {
               Throwable var76 = var62;

               while (var76.getCause() != null && var76.getCause() != var76) {
                  var76 = var76.getCause();
               }

               var1.sendMessage("[CrusstyGen] cruscover failed: " + var76);
            }

            return true;
         }
      } else if (var2.getName().equals("crusgenstats")) {
         if (var4.length >= 1 && var4[0].equalsIgnoreCase("reset")) {
            GenStats.reset();
            DecoStats.reset();
            CarverStats.reset();

            try {
               ChunkGenNative.fill263ProfReset();
            } catch (Throwable var42) {
            }

            try {
               ChunkGenNative.resetJniProf();
            } catch (Throwable var41) {
            }

            try {
               Class.forName("com.planeta.crussty.CoverStage").getMethod("reset").invoke(null);
            } catch (Throwable var40) {
            }

            var1.sendMessage("[CrusstyGen] stats window reset");
            return true;
         } else if (var4.length >= 4 && var4[0].equalsIgnoreCase("window")) {
            try {
               int var63 = Integer.parseInt(var4[1]);
               int var6 = Integer.parseInt(var4[2]);
               int var7 = Integer.parseInt(var4[3]);
               GenStats.window(var63, var6, var7);

               try {
                  ChunkGenNative.fill263ProfReset();
               } catch (Throwable var44) {
               }

               var1.sendMessage("[CrusstyGen] window armed [" + var63 + ".." + (var63 + var7) + "," + var6 + ".." + (var6 + var7) + "]");

               try {
                  Class.forName("com.planeta.crussty.CoverStage")
                     .getMethod("onWindowArmed", JavaPlugin.class, World.class, int.class, int.class, int.class)
                     .invoke(null, this, this.getServer().getWorlds().get(0), var63, var6, var7);
               } catch (Throwable var43) {
               }
            } catch (NumberFormatException var45) {
               var1.sendMessage("[CrusstyGen] window: bad coords");
            }

            return true;
         } else if (var4.length >= 1 && var4[0].equalsIgnoreCase("wincount")) {
            var1.sendMessage("window_inside=" + GenStats.winInside() + " window_deco_inside=" + GenStats.winDecoInside());
            return true;
         } else if (var4.length >= 1 && var4[0].equalsIgnoreCase("winhist")) {
            var1.sendMessage(GenStats.winHistLine());
            return true;
         } else {
            StringBuilder var5 = new StringBuilder(cpuLine())
               .append(" | ")
               .append(CarverStats.snapshot())
               .append(" | [CrusstyGen] native noise stage: ")
               .append(GenStats.snapshot())
               .append(" | [CrusstyGen] honest window: ")
               .append(GenStats.windowSnapshot());

            try {
               var5.append(" | [CrusstyGen] native deco stage: ")
                  .append(DecoStats.snapshot())
                  .append(DecoStats.delegateNames())
                  .append(DecoStats.surviveHist())
                  .append(DecoStats.hTyHist());
            } catch (Throwable var50) {
            }

            try {
               var5.append(" | [CrusstyGen] fill263 prof: ").append(ChunkGenNative.fill263Prof());
            } catch (Throwable var49) {
            }

            try {
               var5.append(" | [CrusstyGen] ").append(ChunkGenNative.profStatsGlobal());
            } catch (Throwable var48) {
            }

            try {
               var5.append(" | [CrusstyGen] ").append((String)Class.forName("com.planeta.crussty.LightDivert").getMethod("statsLine").invoke(null));
            } catch (Throwable var47) {
            }

            try {
               var5.append(" | [CrusstyGen] ").append((String)Class.forName("com.planeta.crussty.CoverStage").getMethod("statsLine").invoke(null));
            } catch (Throwable var46) {
            }

            var1.sendMessage(var5.toString());
            return true;
         }
      } else {
         return false;
      }
   }

   private static String cpuLine() {
      String var0 = CPU_LINE;
      if (var0 != null) {
         return var0;
      } else {
         String var1 = "unknown";
         String var2 = "";

         try (Scanner var3 = new Scanner(new File("/proc/cpuinfo"))) {
            var3.useDelimiter("\n");

            while (var3.hasNext()) {
               String var4 = var3.next();
               if (var4.startsWith("model name") && var1.equals("unknown")) {
                  int var5 = var4.indexOf(58);
                  if (var5 >= 0) {
                     var1 = var4.substring(var5 + 1).trim();
                  }
               }

               if (var4.startsWith("flags") && var2.isEmpty()) {
                  int var12 = var4.indexOf(58);
                  if (var12 >= 0) {
                     var2 = var4.substring(var12 + 1);
                  }
               }
            }
         } catch (Throwable var8) {
         }

         boolean var10 = var2.contains(" avx2");
         boolean var11 = var2.contains(" avx512f");
         var0 = "[CrusstyGen] [cpu] " + var1 + " cores=" + Runtime.getRuntime().availableProcessors() + " avx2=" + var10 + " avx512f=" + var11;
         CPU_LINE = var0;
         return var0;
      }
   }
}
