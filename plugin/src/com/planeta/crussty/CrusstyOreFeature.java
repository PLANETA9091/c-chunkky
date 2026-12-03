package com.planeta.crussty;

import com.mojang.serialization.MapCodec;
import java.lang.reflect.Field;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.AbstractOreFeature;
import net.minecraft.world.level.levelgen.feature.BlockReplacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.RuleTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest;

public final class CrusstyOreFeature extends AbstractOreFeature {
   public final String featureName;
   public final int oreSize;
   public final float oreDiscard;
   public final String[] targetTags;
   public final String[] targetStates;
   private final AbstractOreFeature vanilla;

   CrusstyOreFeature(String var1, AbstractOreFeature var2) {
      super(List.of(), 0, 0.0F);
      this.featureName = var1;
      this.vanilla = var2;
      this.oreSize = var2.size();
      this.oreDiscard = var2.discardChanceOnAirExposure();
      List var3 = var2.targetStates();
      this.targetTags = new String[var3.size()];
      this.targetStates = new String[var3.size()];

      for (int var4 = 0; var4 < var3.size(); var4++) {
         BlockReplacement var5 = (BlockReplacement)var3.get(var4);
         RuleTest var6 = var5.target();
         if (var6 instanceof TagMatchTest var7) {
            try {
               Field var8 = TagMatchTest.class.getDeclaredField("tag");
               var8.setAccessible(true);
               TagKey var9 = (TagKey)var8.get(var7);
               this.targetTags[var4] = var9.location().toString();
            } catch (Throwable var10) {
               this.targetTags[var4] = "TagMatchTest?";
            }
         } else {
            this.targetTags[var4] = var6.getClass().getSimpleName();
         }

         this.targetStates[var4] = var5.state().toString();
      }
   }

   public MapCodec<? extends AbstractOreFeature> codec() {
      return this.vanilla.codec();
   }

   public boolean place(WorldGenLevel var1, ChunkGenerator var2, RandomSource var3, BlockPos var4) {
      if (!OreHook.on()) {
         return this.vanilla.place(var1, var2, var3, var4);
      } else {
         Boolean var5 = OreHook.place(this.featureName, this.oreSize, this.oreDiscard, this.targetTags, this.targetStates, var1, var2, var3, var4);
         return var5 == null ? this.vanilla.place(var1, var2, var3, var4) : var5;
      }
   }
}
