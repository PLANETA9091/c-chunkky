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

/**
 * cont-197: dump the LIVE resolved placed-feature configs for the deleg
 * targets — the DataFixer-applied field values as the server actually runs
 * them (pack JSON arrives with pre-121 field names; the DFU migration fills
 * the defaults at boot; the registry holds the RESOLVED config). Reading the
 * values here removes the guesswork the cont-196 park was about ("угадать
 * дефолты = паритет-риск"): the Rust ports hard-code EXACTLY these values.
 *
 * 26.3 shape: ConfiguredFeature is GONE — PlacedFeature holds
 * Holder<Feature> where the Feature record itself carries the resolved
 * config fields (place(level, gen, rng, pos) reads them).
 *
 * Usage: /crusdelegdump [name ...]   (no args = the 3 current deleg targets)
 * Invoked reflectively from the main plugin stage (NMS companion class).
 */
public final class DelegDump {
   private DelegDump() {}

   private static final String[] DEFAULTS = {
      "terralith:savanna/dripstone",
      "minecraft:patch_grass_forest",
      "minecraft:cave_vines"
   };

   public static void dump(org.bukkit.World world, org.bukkit.command.CommandSender out, String[] names) {
      var targets = (names == null || names.length == 0) ? DEFAULTS : names;
      try {
         Object handle = world.getClass().getMethod("getHandle").invoke(world);
         Registry<PlacedFeature> rf = ((ServerLevel) handle)
            .registryAccess().lookupOrThrow(Registries.PLACED_FEATURE);
         for (String name : targets) {
            try {
               Optional<Holder.Reference<PlacedFeature>> ref = rf.get(Identifier.parse(name));
               if (ref.isEmpty()) {
                  out.sendMessage("[deleg] " + name + " : MISSING in placed-feature registry");
                  continue;
               }
               PlacedFeature pf = ref.get().value();
               out.sendMessage("[deleg] " + name + " placed=" + pf.getClass().getName());
               List<PlacementModifier> mods = placedModifiers(pf);
               int mi = 0;
               for (PlacementModifier m : mods) {
                  out.sendMessage("[deleg]   placement[" + (mi++) + "] = " + modifierString(m));
               }
               // 26.3: the placed feature holds Holder<Feature> — the feature
               // record fields ARE the resolved config.
               for (Field f : PlacedFeature.class.getDeclaredFields()) {
                  if (Holder.class.isAssignableFrom(f.getType())) {
                     f.setAccessible(true);
                     Object v = f.get(pf);
                     if (v instanceof Holder<?> h && h.value() instanceof Feature) {
                        Feature feat = (Feature) h.value();
                        out.sendMessage("[deleg]   feature=" + feat.getClass().getName());
                        dumpConfig(out, feat, "     ");
                     }
                  }
               }
            } catch (Throwable t) {
               out.sendMessage("[deleg] " + name + " FAILED: " + t);
            }
         }
      } catch (Throwable t) {
         out.sendMessage("[CrusstyGen] crusdelegdump failed: " + t);
      }
   }

   static List<PlacementModifier> placedModifiers(PlacedFeature pf) {
      try {
         Field f = PlacedFeature.class.getDeclaredField("placement");
         f.setAccessible(true);
         @SuppressWarnings("unchecked")
         List<PlacementModifier> mods = (List<PlacementModifier>) f.get(pf);
         return mods;
      } catch (Throwable t) {
         for (Field f : PlacedFeature.class.getDeclaredFields()) {
            if (List.class.isAssignableFrom(f.getType())) {
               try {
                  f.setAccessible(true);
                  Object v = f.get(pf);
                  if (v instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof PlacementModifier) {
                     @SuppressWarnings("unchecked")
                     List<PlacementModifier> mods = (List<PlacementModifier>) v;
                     return mods;
                  }
               } catch (Throwable ignored) {}
            }
         }
         throw new RuntimeException("placement field: " + t);
      }
   }

   static String modifierString(PlacementModifier m) {
      // PlacementModifier subclasses are records with nested primitives or
      // holders — toString is the honest resolved dump.
      String s = String.valueOf(m);
      if (s.length() > 400) s = s.substring(0, 400) + "...";
      return s;
   }

   static void dumpConfig(org.bukkit.command.CommandSender out, Object cfg, String indent) {
      if (cfg == null) return;
      Class<?> c = cfg.getClass();
      for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
         boolean any = false;
         for (Field f : k.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            try {
               f.setAccessible(true);
               Object v = f.get(cfg);
               String vs = String.valueOf(v);
               if (vs.length() > 300) vs = vs.substring(0, 300) + "...";
               out.sendMessage("[deleg] " + indent + (k == c ? "" : "super.") + f.getName()
                  + " = " + vs);
               any = true;
            } catch (Throwable t) {
               out.sendMessage("[deleg] " + indent + f.getName() + " FAILED: " + t);
            }
         }
         if (any && k == c) {
            out.sendMessage("[deleg] " + indent + "-- record " + c.getName());
         }
      }
   }
}
