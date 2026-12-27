# cont-237 build artifacts

## phase 1 (serve-stash, record 2026-12-27)
- `ServeAgent.java` — premain + ClassFileTransformer: MoonriseRegionFileIO loadDataAsync
  (Completable 6-arg + BiConsumer 7-arg) head-hooks, scheduleSave CompoundTag + lazy
  Completable-overload put-hooks. CL-изоляция paper: addURL/defineClass bootstrap.
- `ServeStash.java` — CompoundTag stash (per-level LRU + pos-only GLOBAL), kill
  CRUS_SERVE_STASH=0, diag CRUS_SERVE_STASH_DIAG=1.
- serveagent.jar built 2026-12-27 (phase-1 lineage; backup serveagent.jar.cont237p1.bak).

## phase 2 (unload-freeze, record 2026-12-27)
- serveagent.jar md5 **7088a9c5932465588b1225783714587f** — deployed build used for
  FRZ1/FRZ2/FRZ3/K2/TL1-TL4 legs (server263 boot marker: loadHooks=2 saveHooks=2
  freezeHook=1 ticketOps=2).
- New hooks: `ChunkUnloadQueue.addChunk(II)Z` head (freeze → true без очереди),
  `ChunkHolderManager.add/removeTicketAtLevel(TicketType;JIObject;Z)Z` head (freeze refresh).
- New env: `CRUS_SERVE_FREEZE` (=0 kill), `CRUS_SERVE_FREEZE_MS` (default 1200),
  `CRUS_SERVE_TL=1` (pass-timeline grid25 dump, diag only).
- Sources: ServeAgent.java md5 4162cfdf, ServeStash.java md5 85881603 (committed).
- Build: javac 25 (cp237.txt classpath) → jar uf serveagent.jar (com/planeta/crussty classes).
- Verdict artifacts: bench/freeze237_walls.txt, bench/freeze237_voxeldiff.txt.
- Canon untouched: so 0187bd4e + jar 39f39426 (agent = env-уровень).
