/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.mojang.serialization.MapCodec
 *  net.minecraft.core.BlockPos
 *  net.minecraft.tags.TagKey
 *  net.minecraft.util.RandomSource
 *  net.minecraft.world.level.WorldGenLevel
 *  net.minecraft.world.level.chunk.ChunkGenerator
 *  net.minecraft.world.level.levelgen.feature.AbstractOreFeature
 *  net.minecraft.world.level.levelgen.feature.BlockReplacement
 *  net.minecraft.world.level.levelgen.structure.templatesystem.RuleTest
 *  net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest
 */
package com.planeta.crussty;

import com.mojang.serialization.MapCodec;
import com.planeta.crussty.OreHook;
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

public final class CrusstyOreFeature
extends AbstractOreFeature {
    public final String featureName;
    public final int oreSize;
    public final float oreDiscard;
    public final String[] targetTags;
    public final String[] targetStates;
    private final AbstractOreFeature vanilla;

    CrusstyOreFeature(String string, AbstractOreFeature abstractOreFeature) {
        super(List.of(), 0, 0.0f);
        this.featureName = string;
        this.vanilla = abstractOreFeature;
        this.oreSize = abstractOreFeature.size();
        this.oreDiscard = abstractOreFeature.discardChanceOnAirExposure();
        List list = abstractOreFeature.targetStates();
        this.targetTags = new String[list.size()];
        this.targetStates = new String[list.size()];
        for (int i = 0; i < list.size(); ++i) {
            BlockReplacement blockReplacement = (BlockReplacement)list.get(i);
            RuleTest ruleTest = blockReplacement.target();
            if (ruleTest instanceof TagMatchTest) {
                TagMatchTest tagMatchTest = (TagMatchTest)ruleTest;
                try {
                    Field field = TagMatchTest.class.getDeclaredField("tag");
                    field.setAccessible(true);
                    TagKey tagKey = (TagKey)field.get(tagMatchTest);
                    this.targetTags[i] = tagKey.location().toString();
                }
                catch (Throwable throwable) {
                    this.targetTags[i] = "TagMatchTest?";
                }
            } else {
                this.targetTags[i] = ruleTest.getClass().getSimpleName();
            }
            this.targetStates[i] = blockReplacement.state().toString();
        }
    }

    public MapCodec<? extends AbstractOreFeature> codec() {
        return this.vanilla.codec();
    }

    public boolean place(WorldGenLevel worldGenLevel, ChunkGenerator chunkGenerator, RandomSource randomSource, BlockPos blockPos) {
        if (!OreHook.on()) {
            return this.vanilla.place(worldGenLevel, chunkGenerator, randomSource, blockPos);
        }
        Boolean bl = OreHook.place(this.featureName, this.oreSize, this.oreDiscard, this.targetTags, this.targetStates, worldGenLevel, chunkGenerator, randomSource, blockPos);
        return bl == null ? this.vanilla.place(worldGenLevel, chunkGenerator, randomSource, blockPos) : bl.booleanValue();
    }
}

