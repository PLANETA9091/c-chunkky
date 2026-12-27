/*
 * Decompiled with CFR 0.152.
 */
package com.planeta.crussty;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.CodeSource;

public final class ChunkGenNative {
    private static String moduleNativePath() {
        try {
            Path path;
            CodeSource codeSource = ChunkGenNative.class.getProtectionDomain().getCodeSource();
            if (codeSource == null || codeSource.getLocation() == null) {
                return null;
            }
            Path path2 = Path.of(codeSource.getLocation().toURI());
            Path path3 = path = path2.getParent() == null ? null : path2.getParent().resolve("CrusstyGen.crussty-native");
            if (path != null && Files.isRegularFile(path, new LinkOption[0])) {
                String string = Files.readString(path).trim();
                return string.isEmpty() ? null : string;
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        return null;
    }

    public static native long newCtx(long var0, int var2, int var3, int var4);

    public static native void decoProfMark();

    public static native long newCtxAssets(long var0, int var2, String[] var3, byte[][] var4);

    public static native void freeCtx(long var0);

    public static native void fill(long var0, int var2, int var3, short[] var4);

    public static native String[] ctxBiomeNames(long var0);

    public static native int fillBiomes(long var0, int var2, int var3, int[] var4);

    public static native int biome263Probe(long var0, int var2, int var3, int var4, long[] var5);

    public static native String[] surfaceStates(long var0);

    public static native int surfaceSetIds(long var0, short[] var2);

    public static native int surfaceSetTemps(long var0, float[] var2, boolean[] var3);

    public static native String[] decoStates(long var0);

    public static native String[][] decoPlan(long var0);

    public static native int decoChunkPlan(long var0, String[] var2, int[] var3);

    public static native int decoRunFeature(long var0, long var2, long var4, int var6, int var7, int var8, int var9, int var10, int var11, Object var12, int[] var13);

    public static native int decoRunBatch(long var0, long var2, long var4, int var6, int var7, int var8, int var9, int[] var10, int var11, int var12, Object var13, int[] var14, int[] var15, int[] var16);

    public static native int decoRunBatchOffload(long var0, long var2, long var4, int var6, int var7, int var8, int var9, int[] var10, int var11, int var12, Object var13, int[] var14, int[] var15, int[] var16, Object var17);

    public static native long decoDecoSeed(long var0, int var2, int var3);

    public static native void decoChunkBegin(long var0, int var2, int var3, int var4, long var5);

    public static native void decoOpsDropped(long var0, int[] var2, int var3);

    public static native void decoDelegateMark(long var0);

    public static native int decoSnapTakeTouched(long var0);

    public static native int decoSnapPoolClear(long var0);

    public static native void decoSetFlags(long var0, byte[] var2);

    public static native void decoBiomeFeaturesFull(long var0, String[] var2, String[] var3);

    public static native int oreRunConfigured(long var0, long var2, long var4, int var6, int var7, int var8, int var9, int var10, int var11, int var12, String var13, Object var14, int[] var15);

    public static native int fillMarked(long var0, int var2, int var3, short[] var4, long[] var5);

    public static native void carverSetEnabled(long var0, boolean var2);

    public static native int fillBeard(long var0, int var2, int var3, short[] var4, long[] var5, int[] var6);

    public static native int fillBatch(long var0, int[] var2, short[] var3, long[] var4, int[] var5, int var6);

    public static native int baseHeight(long var0, int var2, int var3, int var4);

    public static native String profStatsGlobal();

    public static native String fill263Prof();

    public static native void fill263ProfReset();

    public static native void resetJniProf();

    public static native int carve(long var0, int var2, int var3, long var4, int[] var6, long[] var7, short[] var8);

    public static native int carveOps(long var0, long[] var2);

    public static native int carveMarks(long var0, long[] var2);

    public static native int carveApply(long var0, int var2, int var3, long var4, int[] var6, long[] var7, short[] var8, long[] var9, long[] var10, boolean var11);

    public static native int packSections(short[] var0, int var1, int[] var2, byte[] var3, byte[] var4, byte[] var5, byte[] var6, byte[] var7, long[] var8, int[] var9, long[] var10, int[] var11, int[] var12, short[] var13, int[] var14);

    public static native int fillBeardPack(long var0, int var2, int var3, short[] var4, long[] var5, int[] var6, int var7, int[] var8, byte[] var9, byte[] var10, byte[] var11, byte[] var12, byte[] var13, long[] var14, int[] var15, long[] var16, int[] var17, int[] var18, short[] var19, int[] var20);

    private ChunkGenNative() {
    }

    static {
        Throwable throwable = null;
        String string = null;
        try {
            string = ChunkGenNative.moduleNativePath();
        }
        catch (Throwable throwable2) {
            // empty catch block
        }
        boolean bl = false;
        if (string != null) {
            try {
                System.load(string);
                bl = true;
                System.err.println("[CrusstyGen] natives bound via CRUSSTY module: " + string);
            }
            catch (Throwable throwable3) {
                throwable = throwable3;
            }
        }
        if (!bl) {
            try {
                System.loadLibrary("crussty_chunkgen");
            }
            catch (Throwable throwable4) {
                if (throwable != null) {
                    throwable4.addSuppressed(throwable);
                }
                throw throwable4;
            }
        }
    }
}

