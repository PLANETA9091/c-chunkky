package com.planeta.crussty;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.List;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * cont-237 serve-agent: instruments MoonriseRegionFileIO at classload time.
 *
 * Hooks (head insertion, fall-through on miss):
 *  1. loadDataAsync(ServerLevel,int,int,RegionFileType,boolean,Priority) -> Completable
 *     -> ServeStash.onLoadComp; hit = return pre-completed Completable (skip disk read
 *        + decompress + NBT parse).
 *  2. loadDataAsync(ServerLevel,int,int,RegionFileType,BiConsumer<CompoundTag,Throwable>,boolean) -> Cancellable
 *     -> ServeStash.onLoadBi; hit = deliver tag to the consumer, return no-op Cancellable.
 *  3. scheduleSave(ServerLevel,int,int,CompoundTag,RegionFileType,Priority)
 *     -> ServeStash.onSave (stash the exact tag being written).
 *
 * Frame handling: the save hook is straight-line (entry frame unchanged). The load hooks
 * end in a new jump target, so an explicit F_FULL frame is emitted for it; the original
 * entry frame of the subsequent (original first) instruction remains valid because the
 * fall-through path leaves (locals, stack) identical to method entry.
 */
public final class ServeAgent {
    private static final String IO_CLASS = "ca/spottedleaf/moonrise/patches/chunk_system/io/MoonriseRegionFileIO";
    private static final String UNLOAD_CLASS = "ca/spottedleaf/moonrise/patches/chunk_system/queue/ChunkUnloadQueue";
    private static final String CHM_CLASS = "ca/spottedleaf/moonrise/patches/chunk_system/scheduling/ChunkHolderManager";
    private static final String STASH = "com/planeta/crussty/ServeStash";
    private static final String RFT_DESC = "Lca/spottedleaf/moonrise/patches/chunk_system/io/MoonriseRegionFileIO$RegionFileType;";
    private static final String RFT_INT = "ca/spottedleaf/moonrise/patches/chunk_system/io/MoonriseRegionFileIO$RegionFileType";
    private static final String COMPLETABLE_INT = "ca/spottedleaf/concurrentutil/completable/Completable";
    private static final String CANCELLABLE_INT = "ca/spottedleaf/concurrentutil/executor/Cancellable";

    public static void premain(String args, Instrumentation inst) {
        try {
            agentJarPath = new java.io.File(ServeAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getAbsolutePath();
        } catch (Throwable t) {
            agentJarPath = "/home/z/my-project/build237/serveagent.jar";
        }
        inst.addTransformer(new Transformer(), false);
        System.out.println("[serve-agent] armed at " + agentJarPath + ", CRUS_SERVE_STASH=" + System.getenv("CRUS_SERVE_STASH")
            + " cap=" + System.getenv("CRUS_SERVE_STASH_CAP")
            + " freeze=" + System.getenv("CRUS_SERVE_FREEZE")
            + " freezeMs=" + System.getenv("CRUS_SERVE_FREEZE_MS")
            + " freezeCapMs=" + System.getenv("CRUS_SERVE_FREEZE_CAP_MS"));
    }

    static volatile String agentJarPath = "/home/z/my-project/build237/serveagent.jar";
    static volatile boolean clInjected = false;

    /**
     * Paper 26.3 isolates server classes in a bootstrap classloader that does NOT
     * delegate to the system classloader, so ServeStash must be made findable there:
     * either addURL on a URLClassLoader or a reflective defineClass of the agent classes.
     */
    static synchronized void ensureStashVisible(ClassLoader cl) {
        if (cl == null || cl == ServeAgent.class.getClassLoader() || clInjected) return;
        try {
            java.lang.reflect.Method m = java.net.URLClassLoader.class.getDeclaredMethod("addURL", java.net.URL.class);
            m.setAccessible(true);
            m.invoke(cl, new java.io.File(agentJarPath).toURI().toURL());
            clInjected = true;
            System.out.println("[serve-agent] agent jar added to server classloader " + cl.getClass().getName());
        } catch (Throwable addUrlFail) {
            try {
                byte[][] defs = { readAgentResource("com/planeta/crussty/ServeStash$LRU.class"),
                                  readAgentResource("com/planeta/crussty/ServeStash.class") };
                java.lang.reflect.Method dm = ClassLoader.class.getDeclaredMethod(
                    "defineClass", String.class, byte[].class, int.class, int.class);
                dm.setAccessible(true);
                dm.invoke(cl, "com.planeta.crussty.ServeStash$LRU", defs[0], 0, defs[0].length);
                dm.invoke(cl, "com.planeta.crussty.ServeStash", defs[1], 0, defs[1].length);
                clInjected = true;
                System.out.println("[serve-agent] ServeStash defined into server classloader " + cl.getClass().getName());
            } catch (Throwable defineFail) {
                System.out.println("[serve-agent] stash visibility FAILED: addURL=" + addUrlFail + " define=" + defineFail);
            }
        }
    }

    static byte[] readAgentResource(String path) throws Exception {
        try (java.io.InputStream in = ServeAgent.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("missing agent resource " + path);
            return in.readAllBytes();
        }
    }

    static final class Transformer implements ClassFileTransformer {
        static final java.util.Set<String> PROBE_CLASSES = new java.util.HashSet<>();

        @Override
        public byte[] transform(ClassLoader cl, String cn, Class<?> redefined, ProtectionDomain pd, byte[] b) {
            boolean stashTarget = IO_CLASS.equals(cn);
            boolean unloadTarget = UNLOAD_CLASS.equals(cn);
            boolean chmTarget = CHM_CLASS.equals(cn);
            boolean probeTarget = PROBE_CLASSES.contains(cn);
            if (!stashTarget && !unloadTarget && !chmTarget && !probeTarget) return null;
            try {
                ensureStashVisible(cl);
                if (stashTarget) return patch(b);
                if (unloadTarget) return patchUnload(b);
                if (chmTarget) return patchTicketOps(b);
                return probePatch(cn, b);
            } catch (Throwable t) {
                t.printStackTrace();
                return null;
            }
        }
    }

    /**
     * cont-237 phase 2 ticket-op refresh: head hooks on the 5-arg internal
     * addTicketAtLevel/removeTicketAtLevel. Any ticket op (the native waves add and
     * remove their wave tickets) refreshes the freeze window so the wave-end unload
     * attempts stay frozen until the pass cycle is over.
     */
    static byte[] patchTicketOps(byte[] src) throws Exception {
        ClassNode cn = new ClassNode();
        new ClassReader(src).accept(cn, 0);
        int ops = 0;
        for (MethodNode mn : cn.methods) {
            boolean isAdd = mn.name.equals("addTicketAtLevel")
                && mn.desc.equals("(Lnet/minecraft/server/level/TicketType;JILjava/lang/Object;Z)Z");
            boolean isRemove = mn.name.equals("removeTicketAtLevel")
                && mn.desc.equals("(Lnet/minecraft/server/level/TicketType;JILjava/lang/Object;Z)Z");
            if (!isAdd && !isRemove) continue;
            InsnList ins = new InsnList();
            ins.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, "onTicketOp", "()V", false));
            mn.instructions.insert(ins);
            ops++;
        }
        if (ops == 0) return null;
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(w);
        System.out.println("[serve-agent] ticket-op refresh hooks added: " + ops);
        return w.toByteArray();
    }

    /**
     * cont-237 phase 2 unload-freeze: head hook on ChunkUnloadQueue.addChunk(II)Z.
     * While the freeze window is active (recent load activity), the hook returns true
     * (= "added", but nothing queued) so holders survive between waves; otherwise the
     * vanilla body runs verbatim. Same frame discipline as the load hooks.
     */
    static byte[] patchUnload(byte[] src) throws Exception {
        ClassNode cn = new ClassNode();
        new ClassReader(src).accept(cn, 0);
        boolean changed = false;
        for (MethodNode mn : cn.methods) {
            if (!mn.name.equals("addChunk") || !mn.desc.equals("(II)Z")) continue;
            InsnList ins = new InsnList();
            ins.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, "onUnloadQueueAdd", "()Z", false));
            JumpInsnNode ifEq = new JumpInsnNode(Opcodes.IFEQ, null);
            ins.add(ifEq);
            ins.add(new InsnNode(Opcodes.ICONST_1));
            ins.add(new InsnNode(Opcodes.IRETURN));
            ins.add(new FrameNode(Opcodes.F_FULL, 3,
                new Object[] { cn.name, Opcodes.INTEGER, Opcodes.INTEGER }, 0, new Object[0]));
            LabelNode ln = new LabelNode();
            ins.add(ln);
            ifEq.label = ln;
            mn.instructions.insert(ins);
            changed = true;
            System.out.println("[serve-agent] unload-freeze hook added: ChunkUnloadQueue.addChunk");
        }
        if (!changed) return null;
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(w);
        System.out.println("[serve-agent] patched " + UNLOAD_CLASS + " freezeHook=1");
        return w.toByteArray();
    }


    /** probe-only patch for the save-path census classes. */
    @SuppressWarnings("unchecked")
    static byte[] probePatch(String className, byte[] src) throws Exception {
        ClassNode cn = new ClassNode();
        new ClassReader(src).accept(cn, 0);
        boolean changed = false;
        for (MethodNode mn : cn.methods) {
            // ===== save-path probes (phase 0) =====
            if (cn.name.equals("net/minecraft/world/level/chunk/storage/SerializableChunkData") && mn.name.equals("write") && mn.desc.equals("()Lnet/minecraft/nbt/CompoundTag;")) {
                // HEAD probe: count every write() entry
                InsnList hd = new InsnList();
                hd.add(new LdcInsnNode("SerChunkData.write"));
                hd.add(new VarInsnNode(Opcodes.ALOAD, 0));
                hd.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/level/chunk/storage/SerializableChunkData", "chunkPos", "()Lnet/minecraft/world/level/ChunkPos;", false));
                hd.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, "chunkPosXY", "(Lnet/minecraft/world/level/ChunkPos;)J", false));
                hd.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, "probeJ", "(Ljava/lang/String;J)V", false));
                mn.instructions.insert(hd);
                // TAIL stash hook: before every ARETURN, stash (this, returned tag)
                int slot = mn.maxLocals + 1;
                for (AbstractInsnNode ain : mn.instructions.toArray()) {
                    if (ain.getOpcode() != Opcodes.ARETURN) continue;
                    InsnList tl = new InsnList();
                    tl.add(new VarInsnNode(Opcodes.ASTORE, slot));
                    tl.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    tl.add(new VarInsnNode(Opcodes.ALOAD, slot));
                    tl.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, "onSerWrite",
                        "(Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;Lnet/minecraft/nbt/CompoundTag;)V", false));
                    tl.add(new VarInsnNode(Opcodes.ALOAD, slot));
                    mn.instructions.insert(ain, tl);
                }
                mn.maxLocals = Math.max(mn.maxLocals, slot + 1);
                changed = true;
                System.out.println("[serve-agent] stash hook added: SerializableChunkData.write");
            }
        }
        if (!changed) return null;
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(w);
        return w.toByteArray();
    }

    static byte[] patch(byte[] src) throws Exception {
        ClassNode cn = new ClassNode();
        new ClassReader(src).accept(cn, 0);
        int loads = 0, saves = 0;
        if ("1".equals(System.getenv("CRUS_SERVE_AGENT_DEBUG"))) {
            for (MethodNode mn : cn.methods) {
                if (mn.name.contains("loadDataAsync") || mn.name.contains("scheduleSave")) {
                    System.out.println("[serve-agent][dbg] " + mn.name + " " + mn.desc);
                }
            }
        }

        for (MethodNode mn : cn.methods) {
            List<Type> at = Arrays.asList(Type.getArgumentTypes(mn.desc));
            boolean compLoad = mn.name.equals("loadDataAsync")
                && mn.desc.endsWith(")Lca/spottedleaf/concurrentutil/completable/Completable;")
                && at.size() == 6
                && at.get(0).getInternalName().equals("net/minecraft/server/level/ServerLevel")
                && at.get(3).getInternalName().equals(RFT_INT)
                && at.get(4).getSort() == Type.BOOLEAN
                && at.get(5).getInternalName().equals("ca/spottedleaf/concurrentutil/util/Priority");
            boolean biLoad = mn.name.equals("loadDataAsync")
                && mn.desc.endsWith(")Lca/spottedleaf/concurrentutil/executor/Cancellable;")
                && at.size() == 7
                && at.get(0).getInternalName().equals("net/minecraft/server/level/ServerLevel")
                && at.get(3).getInternalName().equals(RFT_INT)
                && at.get(4).getInternalName().equals("java/util/function/BiConsumer")
                && at.get(5).getSort() == Type.BOOLEAN
                && at.get(6).getInternalName().equals("ca/spottedleaf/concurrentutil/util/Priority");
            boolean saveHook = mn.name.equals("scheduleSave")
                && mn.desc.equals("(Lnet/minecraft/server/level/ServerLevel;IILnet/minecraft/nbt/CompoundTag;" + RFT_DESC + "Lca/spottedleaf/concurrentutil/util/Priority;)V");
            boolean lazySave = mn.name.equals("scheduleSave")
                && mn.desc.equals("(Lnet/minecraft/server/level/ServerLevel;IILca/spottedleaf/concurrentutil/completable/Completable;Lca/spottedleaf/concurrentutil/executor/PrioritisedExecutor$PrioritisedTask;" + RFT_DESC + "Lca/spottedleaf/concurrentutil/util/Priority;)V");

            if (compLoad || biLoad) {
                InsnList ins = new InsnList();
                ins.add(new VarInsnNode(Opcodes.ALOAD, 0));
                ins.add(new VarInsnNode(Opcodes.ILOAD, 1));
                ins.add(new VarInsnNode(Opcodes.ILOAD, 2));
                ins.add(new VarInsnNode(Opcodes.ALOAD, 3));
                if (biLoad) {
                    ins.add(new VarInsnNode(Opcodes.ALOAD, 4));
                }
                String hook = compLoad ? "onLoadComp" : "onLoadBi";
                String hookDesc = compLoad
                    ? "(Lnet/minecraft/server/level/ServerLevel;II" + RFT_DESC + ")L" + COMPLETABLE_INT + ";"
                    : "(Lnet/minecraft/server/level/ServerLevel;II" + RFT_DESC + "Ljava/util/function/BiConsumer;)L" + CANCELLABLE_INT + ";";
                ins.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, hook, hookDesc, false));
                String retInt = compLoad ? COMPLETABLE_INT : CANCELLABLE_INT;

                ins.add(new InsnNode(Opcodes.DUP));
                JumpInsnNode ifNull = new JumpInsnNode(Opcodes.IFNULL, null);
                ins.add(ifNull);
                ins.add(new InsnNode(Opcodes.ARETURN));

                // explicit frame BEFORE the jump target: (locals = args, stack = [result])
                Object[] locals = new Object[at.size()];
                for (int i = 0; i < at.size(); i++) {
                    Type t = at.get(i);
                    switch (t.getSort()) {
                        case Type.BOOLEAN: case Type.BYTE: case Type.SHORT: case Type.INT:
                            locals[i] = Opcodes.INTEGER; break;
                        case Type.LONG: locals[i] = Opcodes.LONG; break;
                        case Type.FLOAT: locals[i] = Opcodes.FLOAT; break;
                        case Type.DOUBLE: locals[i] = Opcodes.DOUBLE; break;
                        default: locals[i] = t.getInternalName(); break;
                    }
                }
                ins.add(new FrameNode(Opcodes.F_FULL, locals.length, locals, 1, new Object[] { retInt }));

                LabelNode ln = new LabelNode();
                ins.add(ln);
                ins.add(new InsnNode(Opcodes.POP));

                // point the IFNULL at the label (after the frame)
                ifNull.label = ln;

                mn.instructions.insert(ins);
                loads++;

            } else if (lazySave) {
                InsnList ins = new InsnList();
                ins.add(new VarInsnNode(Opcodes.ALOAD, 0));
                ins.add(new VarInsnNode(Opcodes.ILOAD, 1));
                ins.add(new VarInsnNode(Opcodes.ILOAD, 2));
                ins.add(new VarInsnNode(Opcodes.ALOAD, 3));
                ins.add(new VarInsnNode(Opcodes.ALOAD, 5));
                ins.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, "onLazySave",
                    "(Lnet/minecraft/server/level/ServerLevel;IILca/spottedleaf/concurrentutil/completable/Completable;" + RFT_DESC + ")V", false));
                mn.instructions.insert(ins);
                System.out.println("[serve-agent] lazy-save hook added: scheduleSave(Completable overload)");
                saves++;
            } else if (saveHook) {
                InsnList ins = new InsnList();
                ins.add(new VarInsnNode(Opcodes.ALOAD, 0));
                ins.add(new VarInsnNode(Opcodes.ILOAD, 1));
                ins.add(new VarInsnNode(Opcodes.ILOAD, 2));
                ins.add(new VarInsnNode(Opcodes.ALOAD, 3));
                ins.add(new VarInsnNode(Opcodes.ALOAD, 4));
                ins.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STASH, "onSave",
                    "(Lnet/minecraft/server/level/ServerLevel;IILnet/minecraft/nbt/CompoundTag;" + RFT_DESC + ")V", false));
                mn.instructions.insert(ins);
                saves++;
            }
        }

        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(w);
        byte[] out = w.toByteArray();
        System.out.println("[serve-agent] patched " + IO_CLASS + ": loadHooks=" + loads + " saveHooks=" + saves);
        return out;
    }

    private ServeAgent() {}
}
