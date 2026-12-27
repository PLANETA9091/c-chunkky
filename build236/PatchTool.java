import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

/**
 * cont-236 patcher (ASM-tree, frame-safe).
 *
 * Renames hooked originals to <name>$orig (bodies untouched, frames valid)
 * and installs tiny branch-free delegating methods; FrozenCache falls back
 * to the $orig method via reflection on cache miss. wouldSurvive keeps its
 * body; each reg() result is wrapped by FrozenCache.wrapReader (stack-shape
 * neutral, no new branch targets -> no new stackmap frames needed).
 */
public class PatchTool {
    static final String DD = "com/planeta/crussty/DecoDriver";
    static final String FC = "com/planeta/crussty/FrozenCache";
    static final String WGR = "net/minecraft/server/level/WorldGenRegion";

    public static void main(String[] args) throws Exception {
        Path inJar = Paths.get(args[0]);
        Path outJar = Paths.get(args[1]);
        Map<String, byte[]> entries = new HashMap<>();
        byte[] ddBytes = null;
        try (JarInputStream jin = new JarInputStream(Files.newInputStream(inJar))) {
            JarEntry e;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            while ((e = jin.getNextJarEntry()) != null) {
                bos.reset();
                byte[] buf = new byte[8192];
                int n;
                while ((n = jin.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                byte[] data = bos.toByteArray();
                if (e.getName().equals(DD + ".class")) {
                    ddBytes = data;
                }
                entries.put(e.getName(), data);
            }
        }
        if (ddBytes == null) {
            throw new IllegalStateException("DecoDriver.class not found");
        }
        byte[] patched = patchDecoDriver(ddBytes);
        entries.put(DD + ".class", patched);
        // add all FrozenCache classes (outer + nested)
        Path fcDir = Paths.get(args[2]).getParent();
        String fcPrefix = Paths.get(args[2]).getFileName().toString().replace(".class", "");
        try (java.util.stream.Stream<Path> fs = Files.list(fcDir)) {
            for (Path p : fs.toArray(Path[]::new)) {
                String fn = p.getFileName().toString();
                if (fn.startsWith(fcPrefix) && fn.endsWith(".class")) {
                    entries.put("com/planeta/crussty/" + fn, Files.readAllBytes(p));
                }
            }
        }
        try (JarOutputStream jout = new JarOutputStream(Files.newOutputStream(outJar))) {
            for (Map.Entry<String, byte[]> en : entries.entrySet()) {
                jout.putNextEntry(new ZipEntry(en.getKey()));
                jout.write(en.getValue());
                jout.closeEntry();
            }
        }
        System.out.println("patched jar written: " + outJar);
    }

    static byte[] patchDecoDriver(byte[] src) throws Exception {
        ClassNode cn = new ClassNode();
        new ClassReader(src).accept(cn, 0);

        boolean didSnap = false;
        boolean didRange = false;
        boolean didHm = false;
        boolean didRun = false;
        boolean didSurvive = false;
        boolean didPop = false;

        java.util.List<MethodNode> addLater = new java.util.ArrayList<MethodNode>();
        for (Iterator<MethodNode> it = cn.methods.iterator(); it.hasNext(); ) {
            MethodNode mn = it.next();
            // decoSnapSection(III)[B
            if (mn.name.equals("decoSnapSection") && mn.desc.equals("(III)[B") && !didSnap) {
                didSnap = true;
                renameOrig(cn, mn, "decoSnapSection$orig");
                MethodNode del = new MethodNode(Opcodes.ACC_PUBLIC, "decoSnapSection", "(III)[B", null, null);
                del.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                del.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
                del.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
                del.instructions.add(new VarInsnNode(Opcodes.ILOAD, 3));
                del.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, FC, "snapOrLive",
                    "(Lcom/planeta/crussty/DecoDriver;III)[B", false));
                del.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ARETURN));
                del.maxStack = 4;
                del.maxLocals = 4;
                addLater.add(del);
                continue;
            }
            // decoSnapSectionRange(IIII)[B
            if (mn.name.equals("decoSnapSectionRange") && mn.desc.equals("(IIII)[B") && !didRange) {
                didRange = true;
                renameOrig(cn, mn, "decoSnapSectionRange$orig");
                MethodNode del = new MethodNode(Opcodes.ACC_PUBLIC, "decoSnapSectionRange", "(IIII)[B", null, null);
                del.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                for (int i = 1; i <= 4; i++) {
                    del.instructions.add(new VarInsnNode(Opcodes.ILOAD, i));
                }
                del.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, FC, "snapRangeOrLive",
                    "(Lcom/planeta/crussty/DecoDriver;IIII)[B", false));
                del.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ARETURN));
                del.maxStack = 5;
                del.maxLocals = 5;
                addLater.add(del);
                continue;
            }
            // decoHeightmaps(II)[I
            if (mn.name.equals("decoHeightmaps") && mn.desc.equals("(II)[I") && !didHm) {
                didHm = true;
                renameOrig(cn, mn, "decoHeightmaps$orig");
                MethodNode del = new MethodNode(Opcodes.ACC_PUBLIC, "decoHeightmaps", "(II)[I", null, null);
                del.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                del.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
                del.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
                del.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, FC, "hmOrLive",
                    "(Lcom/planeta/crussty/DecoDriver;II)[I", false));
                del.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ARETURN));
                del.maxStack = 3;
                del.maxLocals = 3;
                addLater.add(del);
                continue;
            }
            // runChunk(JII..)V -> wrapper + renamed body
            if (mn.name.equals("runChunk") && mn.desc.equals("(JIILorg/bukkit/generator/LimitedRegion;Lcom/planeta/crussty/DecoDriver$CachedDeco;)V") && !didRun) {
                didRun = true;
                renameOrig(cn, mn, "runChunk$orig");
                MethodNode del = new MethodNode(Opcodes.ACC_PRIVATE, "runChunk",
                    "(JIILorg/bukkit/generator/LimitedRegion;Lcom/planeta/crussty/DecoDriver$CachedDeco;)V", null, null);
                InsnList il = del.instructions;
                il.add(new VarInsnNode(Opcodes.ALOAD, 0));
                il.add(new VarInsnNode(Opcodes.ALOAD, 0));
                il.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, DD, "reg", "()L" + WGR + ";", false));
                il.add(new VarInsnNode(Opcodes.ILOAD, 3));
                il.add(new VarInsnNode(Opcodes.ILOAD, 4));
                il.add(new MethodInsnNode(Opcodes.INVOKESTATIC, FC, "runHook",
                    "(Ljava/lang/Object;L" + WGR + ";II)V", false));
                il.add(new VarInsnNode(Opcodes.ALOAD, 0));
                il.add(new VarInsnNode(Opcodes.LLOAD, 1));
                il.add(new VarInsnNode(Opcodes.ILOAD, 3));
                il.add(new VarInsnNode(Opcodes.ILOAD, 4));
                il.add(new VarInsnNode(Opcodes.ALOAD, 5));
                il.add(new VarInsnNode(Opcodes.ALOAD, 6));
                il.add(new MethodInsnNode(Opcodes.INVOKESTATIC, FC, "runOrig",
                    "(Ljava/lang/Object;JIILjava/lang/Object;Ljava/lang/Object;)V", false));
                il.add(new org.objectweb.asm.tree.InsnNode(Opcodes.RETURN));
                del.maxStack = 8;
                del.maxLocals = 7;
                addLater.add(del);
                continue;
            }
            // populate head hook (with unconditional early-call logging)
            if (mn.name.equals("populate") && mn.desc.equals("(Lorg/bukkit/generator/WorldInfo;Ljava/util/Random;IILorg/bukkit/generator/LimitedRegion;)V") && !didPop) {
                didPop = true;
                renameOrig(cn, mn, "populate$orig");
                MethodNode del = new MethodNode(Opcodes.ACC_PUBLIC, "populate",
                    "(Lorg/bukkit/generator/WorldInfo;Ljava/util/Random;IILorg/bukkit/generator/LimitedRegion;)V", null, null);
                InsnList il = del.instructions;
                il.add(new VarInsnNode(Opcodes.ILOAD, 3));
                il.add(new VarInsnNode(Opcodes.ILOAD, 4));
                il.add(new MethodInsnNode(Opcodes.INVOKESTATIC, FC, "popHook", "(II)V", false));
                il.add(new VarInsnNode(Opcodes.ALOAD, 0));
                il.add(new VarInsnNode(Opcodes.ALOAD, 1));
                il.add(new VarInsnNode(Opcodes.ALOAD, 2));
                il.add(new VarInsnNode(Opcodes.ILOAD, 3));
                il.add(new VarInsnNode(Opcodes.ILOAD, 4));
                il.add(new VarInsnNode(Opcodes.ALOAD, 5));
                il.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, DD, "populate$orig",
                    "(Lorg/bukkit/generator/WorldInfo;Ljava/util/Random;IILorg/bukkit/generator/LimitedRegion;)V", false));
                il.add(new org.objectweb.asm.tree.InsnNode(Opcodes.RETURN));
                del.maxStack = 6;
                del.maxLocals = 6;
                addLater.add(del);
            }
            // wouldSurvive: wrap reg() results
            if (mn.name.equals("wouldSurvive") && mn.desc.equals("(Ljava/lang/String;III)Z") && !didSurvive) {
                didSurvive = true;
                InsnList il = mn.instructions;
                AbstractInsnNode[] arr = il.toArray();
                int wrapped = 0;
                for (AbstractInsnNode ain : arr) {
                    if (ain instanceof MethodInsnNode) {
                        MethodInsnNode mi = (MethodInsnNode)ain;
                        if (wrapped == 0 && mi.getOpcode() == Opcodes.INVOKEVIRTUAL && mi.owner.equals(DD)
                            && mi.name.equals("reg") && mi.desc.equals("()L" + WGR + ";")) {
                            il.insert(mi, new MethodInsnNode(Opcodes.INVOKESTATIC, FC, "wrapReader",
                                "(L" + WGR + ";)Lnet/minecraft/world/level/LevelReader;", false));
                            wrapped++;
                        }
                    }
                }
                System.out.println("wouldSurvive reg() calls wrapped=" + wrapped);
            }
        }
        cn.methods.addAll(addLater);
        System.out.println("hooks: snap=" + didSnap + " range=" + didRange + " hm=" + didHm
            + " runChunk=" + didRun + " wouldSurvive=" + didSurvive);
        if (!(didSnap && didRange && didHm && didRun && didSurvive)) {
            throw new IllegalStateException("not all hooks applied");
        }
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    static void renameOrig(ClassNode cn, MethodNode mn, String newName) {
        mn.name = newName;
        if ((mn.access & Opcodes.ACC_STATIC) == 0) {
            mn.access |= Opcodes.ACC_PUBLIC;
            mn.access &= ~Opcodes.ACC_PRIVATE;
        }
    }
}
