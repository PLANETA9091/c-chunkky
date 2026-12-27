/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.serialization.DataResult
 *  com.mojang.serialization.DynamicOps
 *  com.mojang.serialization.MapCodec
 *  com.mojang.serialization.MapLike
 *  com.mojang.serialization.RecordBuilder
 *  net.minecraft.core.Holder
 *  net.minecraft.core.Registry
 *  net.minecraft.core.registries.Registries
 *  net.minecraft.resources.Identifier
 *  net.minecraft.resources.ResourceKey
 *  net.minecraft.world.level.biome.Biome
 *  net.minecraft.world.level.biome.BiomeResolver
 *  net.minecraft.world.level.biome.BiomeSource
 *  net.minecraft.world.level.biome.Climate$Sampler
 *  net.minecraft.world.level.biome.Climate$TargetPoint
 *  net.minecraft.world.level.biome.MultiNoiseBiomeSource
 */
package com.planeta.crussty;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import com.planeta.crussty.ChunkGenNative;
import com.planeta.crussty.CrusstyChunkGenerator;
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
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;

public final class NativeBiomeSource
extends BiomeSource {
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

    private NativeBiomeSource(MultiNoiseBiomeSource multiNoiseBiomeSource, CrusstyChunkGenerator.CrusstyFiller crusstyFiller, String[] stringArray, int n, int n2, long l, Registry<Biome> registry) {
        this.vanilla = multiNoiseBiomeSource;
        this.filler = crusstyFiller;
        this.ctxId = l;
        this.sections = n;
        this.minQuartY = n2;
        this.byIndex = new Holder[stringArray.length];
        int n3 = 0;
        for (int i = 0; i < stringArray.length; ++i) {
            Holder<Biome>[] holderArray = null;
            try {
                holderArray = registry.get(Identifier.parse((String)stringArray[i])).orElse(null);
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            if (holderArray == null) {
                ++n3;
                holderArray = registry.get(Identifier.withDefaultNamespace((String)"plains")).orElse(null);
            }
            this.byIndex[i] = holderArray;
        }
        if (n3 > 0) {
            Logger.getLogger("CrusstyGen").warning("NativeBiomeSource: " + n3 + "/" + stringArray.length + " biome names unresolved (plains substituted)");
        }
        if (DBG = "1".equals(System.getenv("CRUS_BIOME_DEBUG"))) {
            IdentityHashMap<Holder<Biome>, String> identityHashMap = new IdentityHashMap<Holder<Biome>, String>();
            for (Holder<Biome> holder : this.byIndex) {
                try {
                    identityHashMap.put(holder, String.valueOf(registry.getKey((Object)((Biome)holder.value()))));
                }
                catch (Throwable throwable) {
                    identityHashMap.put(holder, String.valueOf(holder));
                }
            }
            HOLDER_NAMES = identityHashMap;
            Logger.getLogger("CrusstyGen").info("BIOME_DEBUG active: grid vs vanilla point resolution");
        }
    }

    private static String nameOf(Holder<Biome> holder) {
        IdentityHashMap<Holder<Biome>, String> identityHashMap = HOLDER_NAMES;
        return identityHashMap != null ? identityHashMap.getOrDefault(holder, String.valueOf(holder)) : String.valueOf(holder);
    }

    public static NativeBiomeSource create(MultiNoiseBiomeSource multiNoiseBiomeSource, CrusstyChunkGenerator.CrusstyFiller crusstyFiller, String[] stringArray, int n, int n2, long l, Object object) {
        if (NativeBiomeSource.codecRegistered() == null) {
            Logger.getLogger("CrusstyGen").warning("NativeBiomeSource: codec not registered \u2014 vanilla biome source stays");
            return null;
        }
        try {
            Object object2 = object.getClass().getMethod("registryAccess", new Class[0]).invoke(object, new Object[0]);
            Object object3 = object2.getClass().getMethod("lookupOrThrow", ResourceKey.class).invoke(object2, Registries.BIOME);
            Registry registry = (Registry)object3;
            return new NativeBiomeSource(multiNoiseBiomeSource, crusstyFiller, stringArray, n, n2, l, (Registry<Biome>)registry);
        }
        catch (Throwable throwable) {
            Logger.getLogger("CrusstyGen").warning("NativeBiomeSource create failed: " + String.valueOf(throwable));
            return null;
        }
    }

    protected MapCodec<? extends BiomeSource> codec() {
        return NativeBiomeSource.codecRegistered();
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static MapCodec<BiomeSource> codecRegistered() {
        if (TRIED) {
            return REGISTERED;
        }
        Class<NativeBiomeSource> clazz = NativeBiomeSource.class;
        synchronized (NativeBiomeSource.class) {
            if (!TRIED) {
                REGISTERED = NativeBiomeSource.tryRegisterCodec();
                TRIED = true;
            }
            // ** MonitorExit[var0] (shouldn't be in output)
            return REGISTERED;
        }
    }

    /*
     * WARNING - void declaration
     */
    private static MapCodec<BiomeSource> tryRegisterCodec() {
        try {
            void var5_12;
            Object object;
            Object object2 = Class.forName("net.minecraft.core.registries.BuiltInRegistries").getField("BIOME_SOURCE").get(null);
            Method method = null;
            Method method2 = null;
            Field field = null;
            try {
                method = object2.getClass().getMethod("unfreeze", new Class[0]);
                method2 = object2.getClass().getMethod("freeze", new Class[0]);
            }
            catch (Throwable throwable) {
                // empty catch block
            }
            if (method == null) {
                block6: for (object = object2.getClass(); object != null && field == null; object = object.getSuperclass()) {
                    for (Field field2 : object.getDeclaredFields()) {
                        if (field2.getType() != Boolean.TYPE || !field2.getName().equals("frozen")) continue;
                        field2.setAccessible(true);
                        field = field2;
                        continue block6;
                    }
                }
            }
            if (method != null) {
                method.invoke(object2, new Object[0]);
            } else {
                if (field == null) {
                    throw new IllegalStateException("no unfreeze/frozen on " + object2.getClass().getName());
                }
                field.set(object2, false);
            }
            try {
                object = Identifier.class.getMethod("fromNamespaceAndPath", String.class, String.class).invoke(null, "crussty", "grid");
            }
            catch (Throwable throwable) {
                object = Identifier.parse((String)"crussty:grid");
            }
            Object var5_10 = null;
            for (Method method3 : Class.forName("net.minecraft.core.Registry").getMethods()) {
                Class<?>[] classArray;
                if (!method3.getName().equals("register") || !Modifier.isStatic(method3.getModifiers()) || (classArray = method3.getParameterTypes()).length != 3 || !classArray[0].isInstance(object2) || classArray[1] != Identifier.class) continue;
                Method method4 = method3;
                break;
            }
            if (var5_12 == null) {
                throw new IllegalStateException("no Registry.register(Registry, Identifier, T)");
            }
            Object object3 = var5_12.invoke(null, new Object[]{object2, object, PresetCodec.INSTANCE});
            if (method2 != null) {
                method2.invoke(object2, new Object[0]);
            } else if (field != null) {
                field.set(object2, true);
            }
            Logger.getLogger("CrusstyGen").info("NativeBiomeSource: codec registered as crussty:grid -> " + String.valueOf(object3));
            return PresetCodec.INSTANCE;
        }
        catch (Throwable throwable) {
            Logger.getLogger("CrusstyGen").warning("NativeBiomeSource codec registration failed (vanilla source stays): " + String.valueOf(throwable));
            return null;
        }
    }

    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return Arrays.stream(this.byIndex).distinct();
    }

    public BiomeResolver createResolver(Climate.Sampler sampler) {
        return new GridResolver(this, sampler);
    }

    public BiomeResolver createResolverForChunk(Climate.Sampler sampler, int n, int n2, int n3, int n4, int n5, int n6) {
        return new GridResolver(this, sampler);
    }

    private static String targetPointLongs(Climate.TargetPoint targetPoint) {
        try {
            RecordComponent[] recordComponentArray = targetPoint.getClass().getRecordComponents();
            StringBuilder stringBuilder = new StringBuilder("[");
            for (int i = 0; i < recordComponentArray.length; ++i) {
                if (i > 0) {
                    stringBuilder.append(',');
                }
                Object object = recordComponentArray[i].getAccessor().invoke((Object)targetPoint, new Object[0]);
                stringBuilder.append(object);
            }
            return stringBuilder.append(']').toString();
        }
        catch (Throwable throwable) {
            return "unavailable(" + throwable.getClass().getSimpleName() + ")";
        }
    }

    private static final class PresetCodec
    extends MapCodec<BiomeSource> {
        static final PresetCodec INSTANCE = new PresetCodec();

        private PresetCodec() {
        }

        public <T> RecordBuilder<T> encode(BiomeSource biomeSource, DynamicOps<T> dynamicOps, RecordBuilder<T> recordBuilder) {
            MultiNoiseBiomeSource multiNoiseBiomeSource;
            if (biomeSource instanceof NativeBiomeSource) {
                NativeBiomeSource nativeBiomeSource = (NativeBiomeSource)biomeSource;
                v0 = nativeBiomeSource.vanilla;
            } else {
                v0 = multiNoiseBiomeSource = null;
            }
            if (multiNoiseBiomeSource == null) {
                throw new IllegalStateException("PresetCodec.encode: not a NativeBiomeSource: " + String.valueOf(biomeSource));
            }
            return MultiNoiseBiomeSource.CODEC.encode((Object)multiNoiseBiomeSource, dynamicOps, recordBuilder);
        }

        public <T> DataResult<BiomeSource> decode(DynamicOps<T> dynamicOps, MapLike<T> mapLike) {
            return MultiNoiseBiomeSource.CODEC.decode(dynamicOps, mapLike).map(multiNoiseBiomeSource -> multiNoiseBiomeSource);
        }

        public <T> Stream<T> keys(DynamicOps<T> dynamicOps) {
            return MultiNoiseBiomeSource.CODEC.keys(dynamicOps);
        }
    }

    private final class GridResolver
    implements BiomeResolver {
        private final Climate.Sampler fallback;
        private volatile long cxz;
        private volatile int[] grid;
        final /* synthetic */ NativeBiomeSource this$0;

        GridResolver(NativeBiomeSource nativeBiomeSource, Climate.Sampler sampler) {
            Objects.requireNonNull(nativeBiomeSource);
            NativeBiomeSource nativeBiomeSource2 = nativeBiomeSource;
            Objects.requireNonNull(nativeBiomeSource2);
            this.this$0 = nativeBiomeSource2;
            this.cxz = Long.MIN_VALUE;
            this.fallback = sampler;
        }

        /*
         * WARNING - Removed try catching itself - possible behaviour change.
         */
        public Holder<Biome> getNoiseBiome(int n, int n2, int n3) {
            int n4;
            int n5 = n >> 2;
            int n6 = n3 >> 2;
            long l = (long)n5 << 32 ^ (long)n6 & 0xFFFFFFFFL;
            if (l != this.cxz) {
                GridResolver gridResolver = this;
                synchronized (gridResolver) {
                    if (l != this.cxz) {
                        int[] nArray = new int[this.this$0.sections * 64];
                        this.this$0.filler.fill(0L, n5, n6, nArray);
                        this.grid = nArray;
                        this.cxz = l;
                    }
                }
            }
            if ((n4 = n2 - this.this$0.minQuartY >> 2) >= 0 && n4 < this.this$0.sections) {
                Holder holder;
                int n7 = n4 * 64 + (n & 3) * 16 + (n2 & 3) * 4 + (n3 & 3);
                Holder holder2 = this.this$0.byIndex[this.grid[n7]];
                Holder holder3 = holder = holder2 != null ? holder2 : this.this$0.vanilla.getNoiseBiome(this.fallback.sample(n, n2, n3));
                if (DBG) {
                    long l2;
                    DBG_QUERIES.incrementAndGet();
                    Climate.TargetPoint targetPoint = this.fallback.sample(n, n2, n3);
                    Holder holder4 = this.this$0.vanilla.getNoiseBiome(targetPoint);
                    if (holder4 != holder && (l2 = DBG_MISMATCH.incrementAndGet()) <= 30L) {
                        long[] lArray = new long[7];
                        int n8 = Integer.MIN_VALUE;
                        try {
                            n8 = ChunkGenNative.biome263Probe(this.this$0.ctxId, n, n2, n3, lArray);
                        }
                        catch (Throwable throwable) {
                            lArray[0] = Long.MIN_VALUE;
                        }
                        Logger.getLogger("CrusstyGen").warning("BIOME_DEBUG mismatch #" + l2 + " chunk(" + n5 + "," + n6 + ") quart(" + n + "," + n2 + "," + n3 + ") grid=" + NativeBiomeSource.nameOf((Holder<Biome>)holder) + " point=" + NativeBiomeSource.nameOf((Holder<Biome>)holder4) + " tp=" + NativeBiomeSource.targetPointLongs(targetPoint) + " nprobe=" + (String)(n8 == 0 ? Arrays.toString(lArray) : "err" + n8));
                        if (l2 == 30L) {
                            Logger.getLogger("CrusstyGen").warning("BIOME_DEBUG further mismatches silenced (count continues)");
                        }
                    }
                }
                return holder;
            }
            return this.this$0.vanilla.getNoiseBiome(this.fallback.sample(n, n2, n3));
        }
    }
}

