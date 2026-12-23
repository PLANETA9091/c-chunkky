package com.planeta.crussty.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.util.jar.JarFile;

/**
 * CrusstyAgent — the CRUSSTY runtime Java editor (cont-222).
 *
 * The user-facing capability: ANY loaded Java class can be redefined on the
 * fly with replacement bytecode shipped inside this agent jar. The agent is
 * the delivery mechanism; it carries NO game-logic changes by itself and
 * activates nothing unless explicitly asked via env — the standing rule
 * (every diagnostic/lever rides a gate; parity is untouched by default).
 *
 * Activation paths:
 *   1. -javaagent:/path/CrusstyAgent.jar   (premain, boot-time)
 *   2. dynamic attach (agentmain) — the plugin (or any tool) may load this
 *      jar into a RUNNING jvm via the com.sun.tools.attach API: the same
 *      patch set then applies without a restart.
 *
 * Patch set (env CRUS_AGENT_PATCHES, comma-separated names, default empty):
 *   each name N is redefined from the resource /crussty/patches/<N>.class —
 *   replacement bytecode compiled against the server jar at build time. The
 *   redefinition is a full byte-level swap (the JVM ClassFile verifier runs
 *   on it; a mismatching shape fails loudly and the original stays).
 *
 * Built-in trims (env CRUS_AGENT_PRIO, a number 1..10, default unset):
 *   lowers current threads' priority — scheduling hint only, no semantics.
 *
 * Every action is logged (CRUS_AGENT_LOG=1 prints detail; default: one
 * summary line). Redefinition is JVM-wide and IRREVERSIBLE for the patched
 * class — patches must be verdict-neutral by construction; the parity gates
 * (118/118, decoab, fill/region hashes) re-verify every leg that arms one.
 */
public final class CrusstyAgent {

   private static volatile Instrumentation INS;
   private static final java.util.List<String> APPLIED =
      java.util.Collections.synchronizedList(new java.util.ArrayList<String>());

   public static void premain(String args, Instrumentation ins) {
      boot("premain", args, ins);
   }

   public static void agentmain(String args, Instrumentation ins) {
      boot("agentmain", args, ins);
   }

   private static void boot(String via, String args, Instrumentation ins) {
      INS = ins;
      boolean loud = "1".equals(System.getenv("CRUS_AGENT_LOG"));
      try {
         // optional jar argument: appended to the bootstrap search so patched
         // framework classes resolve their references uniformly
         if (args != null && args.endsWith(".jar") && new java.io.File(args).isFile()) {
            ins.appendToBootstrapClassLoaderSearch(new JarFile(args));
         }
      } catch (Throwable t) {
         if (loud) System.out.println("[crus-agent] bootstrap append failed: " + t);
      }
      int n = applyEnvPatches(loud);
      applyEnvPriorities(loud);
      System.out.println("[crus-agent] " + via + " active, patches=" + n
         + " (redefine-ready=" + (ins != null && ins.isRedefineClassesSupported()) + ")"
         + (loud ? " applied=" + APPLIED : ""));
   }

   /** redefinition entry point for runtime callers (plugin/tools). */
   public static boolean redefine(String internalName, byte[] replacement) {
      Instrumentation ins = INS;
      if (ins == null || !ins.isRedefineClassesSupported()) {
         return false;
      }
      try {
         String dot = internalName.replace('/', '.');
         Class<?> c = Class.forName(dot, false, CrusstyAgent.class.getClassLoader());
         ins.redefineClasses(new ClassDefinition(c, replacement));
         APPLIED.add(internalName);
         System.out.println("[crus-agent] redefined " + internalName
            + " (" + replacement.length + " bytes)");
         return true;
      } catch (Throwable t) {
         System.out.println("[crus-agent] redefine FAILED " + internalName + ": " + t);
         return false;
      }
   }

   /** redefinition from the embedded patch registry. */
   public static boolean redefineFromResources(String patchName) {
      try {
         String res = "/crussty/patches/" + patchName + ".class";
         InputStream in = CrusstyAgent.class.getResourceAsStream(res);
         if (in == null) {
            System.out.println("[crus-agent] patch resource missing: " + res);
            return false;
         }
         ByteArrayOutputStream out = new ByteArrayOutputStream();
         byte[] buf = new byte[8192];
         int r;
         while ((r = in.read(buf)) > 0) {
            out.write(buf, 0, r);
         }
         in.close();
         // the patch name IS the internal class name by convention
         return redefine(patchName, out.toByteArray());
      } catch (IOException e) {
         System.out.println("[crus-agent] patch read failed " + patchName + ": " + e);
         return false;
      }
   }

   private static int applyEnvPatches(boolean loud) {
      String list = System.getenv("CRUS_AGENT_PATCHES");
      if (list == null || list.trim().isEmpty()) {
         return 0;
      }
      int n = 0;
      for (String p : list.split(",")) {
         p = p.trim();
         if (p.isEmpty()) {
            continue;
         }
         if (redefineFromResources(p)) {
            n++;
         }
      }
      return n;
   }

   private static void applyEnvPriorities(boolean loud) {
      String spec = System.getenv("CRUS_AGENT_PRIO");
      if (spec == null || spec.trim().isEmpty()) {
         return;
      }
      final int prio;
      try {
         prio = Integer.parseInt(spec.trim());
      } catch (NumberFormatException e) {
         return;
      }
      Thread[] threads = new Thread[Thread.activeCount() + 16];
      int n = Thread.enumerate(threads);
      for (int i = 0; i < n; i++) {
         Thread t = threads[i];
         if (t != null && t.isAlive()) {
            try {
               t.setPriority(Math.max(Thread.MIN_PRIORITY, Math.min(prio, Thread.MAX_PRIORITY)));
               if (loud) {
                  System.out.println("[crus-agent] prio " + t.getName() + " -> " + prio);
               }
            } catch (Throwable ignored) {
            }
         }
      }
   }

   private CrusstyAgent() {
   }
}
