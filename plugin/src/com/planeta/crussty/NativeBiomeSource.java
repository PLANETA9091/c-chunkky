package com.planeta.crussty;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.Climate.Sampler;
import net.minecraft.world.level.biome.Climate.TargetPoint;

public final class NativeBiomeSource extends BiomeSource {
   private final MultiNoiseBiomeSource vanilla;
   private final CrusstyChunkGenerator.CrusstyFiller filler;
   private final Holder<Biome>[] byIndex;
   private final int minQuartY;
   private final int sections;
   private final long ctxId;
   private static final AtomicLong DBG_QUERIES = new AtomicLong();
   private static final AtomicLong DBG_MISMATCH = new AtomicLong();
   private static volatile boolean DBG;
   private static volatile IdentityHashMap<Holder<Biome>, String> HOLDER_NAMES;
   private static volatile MapCodec<BiomeSource> REGISTERED;
   private static volatile boolean TRIED;

   private NativeBiomeSource(
      MultiNoiseBiomeSource var1, CrusstyChunkGenerator.CrusstyFiller var2, String[] var3, int var4, int var5, long var6, Registry<Biome> var8
   ) {
      this.vanilla = var1;
      this.filler = var2;
      this.ctxId = var6;
      this.sections = var4;
      this.minQuartY = var5;
      this.byIndex = new Holder[var3.length];
      int var9 = 0;

      for (int var10 = 0; var10 < var3.length; var10++) {
         Holder var11 = null;

         try {
            var11 = (Holder)var8.get(Identifier.parse(var3[var10])).orElse(null);
         } catch (Throwable var17) {
         }

         if (var11 == null) {
            var9++;
            var11 = (Holder)var8.get(Identifier.withDefaultNamespace("plains")).orElse(null);
         }

         this.byIndex[var10] = var11;
      }

      if (var9 > 0) {
         Logger.getLogger("CrusstyGen").warning("NativeBiomeSource: " + var9 + "/" + var3.length + " biome names unresolved (plains substituted)");
      }

      DBG = "1".equals(System.getenv("CRUS_BIOME_DEBUG"));
      if (DBG) {
         IdentityHashMap var18 = new IdentityHashMap();

         for (Holder var14 : this.byIndex) {
            try {
               var18.put(var14, String.valueOf(var8.getKey((Biome)var14.value())));
            } catch (Throwable var16) {
               var18.put(var14, String.valueOf(var14));
            }
         }

         HOLDER_NAMES = var18;
         Logger.getLogger("CrusstyGen").info("BIOME_DEBUG active: grid vs vanilla point resolution");
      }
   }

   private static String nameOf(Holder<Biome> var0) {
      IdentityHashMap<Holder<Biome>, String> var1 = HOLDER_NAMES;
      return var1 != null ? var1.getOrDefault(var0, String.valueOf(var0)) : String.valueOf(var0);
   }

   public static NativeBiomeSource create(
      MultiNoiseBiomeSource var0, CrusstyChunkGenerator.CrusstyFiller var1, String[] var2, int var3, int var4, long var5, Object var7
   ) {
      if (codecRegistered() == null) {
         Logger.getLogger("CrusstyGen").warning("NativeBiomeSource: codec not registered — vanilla biome source stays");
         return null;
      } else {
         try {
            Object var8 = var7.getClass().getMethod("registryAccess").invoke(var7);
            Object var9 = var8.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(var8, Registries.BIOME);
            Registry var10 = (Registry)var9;
            return new NativeBiomeSource(var0, var1, var2, var3, var4, var5, var10);
         } catch (Throwable var11) {
            Logger.getLogger("CrusstyGen").warning("NativeBiomeSource create failed: " + var11);
            return null;
         }
      }
   }

   protected MapCodec<? extends BiomeSource> codec() {
      return codecRegistered();
   }

   private static MapCodec<BiomeSource> codecRegistered() {
      if (TRIED) {
         return REGISTERED;
      } else {
         synchronized (NativeBiomeSource.class) {
            if (!TRIED) {
               REGISTERED = tryRegisterCodec();
               TRIED = true;
            }

            return REGISTERED;
         }
      }
   }

   private static MapCodec<BiomeSource> tryRegisterCodec() {
      try {
         Object var0 = Class.forName("net.minecraft.core.registries.BuiltInRegistries").getField("BIOME_SOURCE").get(null);
         Method var1 = null;
         Method var2 = null;
         Field var3 = null;

         try {
            var1 = var0.getClass().getMethod("unfreeze");
            var2 = var0.getClass().getMethod("freeze");
         } catch (Throwable var12) {
         }

         if (var1 == null) {
            for (Class var4 = var0.getClass(); var4 != null && var3 == null; var4 = var4.getSuperclass()) {
               for (Field var8 : var4.getDeclaredFields()) {
                  if (var8.getType() == boolean.class && var8.getName().equals("frozen")) {
                     var8.setAccessible(true);
                     var3 = var8;
                     break;
                  }
               }
            }
         }

         if (var1 != null) {
            var1.invoke(var0);
         } else {
            if (var3 == null) {
               throw new IllegalStateException("no unfreeze/frozen on " + var0.getClass().getName());
            }

            var3.set(var0, false);
         }

         Object var14;
         try {
            var14 = Identifier.class.getMethod("fromNamespaceAndPath", String.class, String.class).invoke(null, "crussty", "grid");
         } catch (Throwable var11) {
            var14 = Identifier.parse("crussty:grid");
         }

         Method var15 = null;

         for (Method var9 : Class.forName("net.minecraft.core.Registry").getMethods()) {
            if (var9.getName().equals("register") && Modifier.isStatic(var9.getModifiers())) {
               Class[] var10 = var9.getParameterTypes();
               if (var10.length == 3 && var10[0].isInstance(var0) && var10[1] == Identifier.class) {
                  var15 = var9;
                  break;
               }
            }
         }

         if (var15 == null) {
            throw new IllegalStateException("no Registry.register(Registry, Identifier, T)");
         } else {
            Object var17 = var15.invoke(null, var0, var14, NativeBiomeSource.PresetCodec.INSTANCE);
            if (var2 != null) {
               var2.invoke(var0);
            } else if (var3 != null) {
               var3.set(var0, true);
            }

            Logger.getLogger("CrusstyGen").info("NativeBiomeSource: codec registered as crussty:grid -> " + var17);
            return NativeBiomeSource.PresetCodec.INSTANCE;
         }
      } catch (Throwable var13) {
         Logger.getLogger("CrusstyGen").warning("NativeBiomeSource codec registration failed (vanilla source stays): " + var13);
         return null;
      }
   }

   protected Stream<Holder<Biome>> collectPossibleBiomes() {
      return Arrays.stream(this.byIndex).distinct();
   }

   public BiomeResolver createResolver(Sampler var1) {
      return new NativeBiomeSource.GridResolver(var1);
   }

   public BiomeResolver createResolverForChunk(Sampler var1, int var2, int var3, int var4, int var5, int var6, int var7) {
      return new NativeBiomeSource.GridResolver(var1);
   }

   private static String targetPointLongs(TargetPoint var0) {
      try {
         RecordComponent[] var1 = var0.getClass().getRecordComponents();
         StringBuilder var2 = new StringBuilder("[");

         for (int var3 = 0; var3 < var1.length; var3++) {
            if (var3 > 0) {
               var2.append(',');
            }

            Object var4 = var1[var3].getAccessor().invoke(var0);
            var2.append(var4);
         }

         return var2.append(']').toString();
      } catch (Throwable var5) {
         return "unavailable(" + var5.getClass().getSimpleName() + ")";
      }
   }

   private final class GridResolver implements BiomeResolver {
      private final Sampler fallback;
      private volatile long cxz;
      private volatile int[] grid;

      GridResolver(Sampler nullx) {
         Objects.requireNonNull(NativeBiomeSource.this);
         super();
         this.cxz = Long.MIN_VALUE;
         this.fallback = nullx;
      }

      public Holder<Biome> getNoiseBiome(int var1, int var2, int var3) {
         int var4 = var1 >> 2;
         int var5 = var3 >> 2;
         long var6 = (long)var4 << 32 ^ var5 & 4294967295L;
         if (var6 != this.cxz) {
            synchronized (this) {
               if (var6 != this.cxz) {
                  int[] var9 = new int[NativeBiomeSource.this.sections * 64];
                  NativeBiomeSource.this.filler.fill(0L, var4, var5, var9);
                  this.grid = var9;
                  this.cxz = var6;
               }
            }
         }

         int var8 = var2 - NativeBiomeSource.this.minQuartY >> 2;
         if (var8 >= 0 && var8 < NativeBiomeSource.this.sections) {
            int var21 = var8 * 64 + (var1 & 3) * 16 + (var2 & 3) * 4 + (var3 & 3);
            Holder var10 = NativeBiomeSource.this.byIndex[this.grid[var21]];
            Holder var11 = var10 != null ? var10 : NativeBiomeSource.this.vanilla.getNoiseBiome(this.fallback.sample(var1, var2, var3));
            if (NativeBiomeSource.DBG) {
               NativeBiomeSource.DBG_QUERIES.incrementAndGet();
               TargetPoint var12 = this.fallback.sample(var1, var2, var3);
               Holder var13 = NativeBiomeSource.this.vanilla.getNoiseBiome(var12);
               if (var13 != var11) {
                  long var14 = NativeBiomeSource.DBG_MISMATCH.incrementAndGet();
                  if (var14 <= 30L) {
                     long[] var16 = new long[7];
                     int var17 = Integer.MIN_VALUE;

                     try {
                        var17 = ChunkGenNative.biome263Probe(NativeBiomeSource.this.ctxId, var1, var2, var3, var16);
                     } catch (Throwable var19) {
                        var16[0] = Long.MIN_VALUE;
                     }

                     Logger.getLogger("CrusstyGen")
                        .warning(
                           "BIOME_DEBUG mismatch #"
                              + var14
                              + " chunk("
                              + var4
                              + ","
                              + var5
                              + ") quart("
                              + var1
                              + ","
                              + var2
                              + ","
                              + var3
                              + ") grid="
                              + NativeBiomeSource.nameOf(var11)
                              + " point="
                              + NativeBiomeSource.nameOf(var13)
                              + " tp="
                              + NativeBiomeSource.targetPointLongs(var12)
                              + " nprobe="
                              + (var17 == 0 ? Arrays.toString(var16) : "err" + var17)
                        );
                     if (var14 == 30L) {
                        Logger.getLogger("CrusstyGen").warning("BIOME_DEBUG further mismatches silenced (count continues)");
                     }
                  }
               }
            }

            return var11;
         } else {
            return NativeBiomeSource.this.vanilla.getNoiseBiome(this.fallback.sample(var1, var2, var3));
         }
      }
   }

   private static final class PresetCodec extends MapCodec<BiomeSource> {
      static final NativeBiomeSource.PresetCodec INSTANCE = new NativeBiomeSource.PresetCodec();

      public <T> RecordBuilder<T> encode(BiomeSource var1, DynamicOps<T> var2, RecordBuilder<T> var3) {
         MultiNoiseBiomeSource var4 = var1 instanceof NativeBiomeSource var5 ? var5.vanilla : null;
         if (var4 == null) {
            throw new IllegalStateException("PresetCodec.encode: not a NativeBiomeSource: " + var1);
         } else {
            return MultiNoiseBiomeSource.CODEC.encode(var4, var2, var3);
         }
      }

      public <T> DataResult<BiomeSource> decode(DynamicOps<T> var1, MapLike<T> var2) {
         return MultiNoiseBiomeSource.CODEC.decode(var1, var2).map(var0 -> var0);
      }

      public <T> Stream<T> keys(DynamicOps<T> var1) {
         return MultiNoiseBiomeSource.CODEC.keys(var1);
      }
   }
}
