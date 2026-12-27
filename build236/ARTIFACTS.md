# cont-236 phase-2 build artifacts (record 2026-12-27)

- `CrusstyGen-236.jar` md5 **39f39426ef75aaefe87b989ec98ea83e** — deployed FrozenCache build
  (byte-identical copy lives in server263/plugins/CrusstyGen.jar, md5 verified 2026-12-27).
  Not committed here: repo-wide `*.jar` gitignore.
- Patch base: `CrusstyGen-deployed-backup-ecab5f4e.jar` md5 **ecab5f4efb70854eacbb4230a7a83e2d**
  (cont-235 diag-chain head; also untracked, md5 recorded).
- Patch lineage: 82868770 (canon) → 19cf4970 → ea8e13b9 → ecab5f4e → (d6a19014 branch) → **39f39426**.
- `PatchTool.java` — ASM patch driver: FrozenCache.runHook injection at runChunk head,
  decoSnapSection/Range/Heightmaps rewire, wouldSurvive → LevelReader proxy,
  kill-switch CRUS_DECO_FROZEN (default on=true).
- `classes/` — patched intermediates; `cp*.txt` — classpath records for the JDK25 build.
- Native side untouched: libcrussty_chunkgen.so **0187bd4e** (canon, bit-exact, deployed).
- Sources in `plugin/src_cont236_decomp/` = CFR 0.152 decompile of 39f39426 (19 classes,
  incl. FrozenCache.java) — recovery record after the campaign git repo was lost; NOT a
  build replacement for plugin/src.
