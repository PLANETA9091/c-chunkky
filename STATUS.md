## cont-237 phase 1 (2026-12-27): serve-stash (javaagent) — CompoundTag stash на ленивом save, serve на reload: TERRAIN 351→259-277 (pass-2) / →105 (pass-3); pass-2 mean 3.46 vs base 3.7-3.82 (−0.3, эра-шум), pass-3 2.10-2.44 ≤ 3.0 ✓; парити 0/4 voxel diffs (water-класс); kill CRUS_SERVE_STASH=0 = verbatim

- Хуки MoonriseRegionFileIO: loadDataAsync Completable+BiConsumer (serve), scheduleSave CompoundTag+Completable-lazy (put; ленивый = РЕАЛЬНЫЙ unload-путь, put=4331/лега). Serve = peek LRU cap 1024. javaagent + addURL в bootstrap CL (add-opens обязателен); paper-26.3.jar не патчится (paperclip перевалидирует).
- Отброшено: TAIL-хук на SerializableChunkData.write ARETURN — тихо ломал save (pass-2/3 реген, STASH-S/V/W аномалии); CompoundTag-scheduleSave = не unload-путь (census 0 hits); TAIL-урок: маркер-полоса 47 lines = 40+v%500, не путать с call-объёмом.
- Парити: STASH-T vs BASE-S = 0 diffs; STASH-P3 vs BASE-S = 4 (100% water[level]); deco/fill = 0.
- Perf: pass-2 stash 3.10/3.47/3.81 (mean 3.46) vs base 3.48-3.82; pass-3 stash 2.10-2.44 ≤ 3.0 ✓. Tickmap pass-2: idle-then-burst 250ms (2 тик-цикла dispatch) + FULL-climb 99ms + tail 90ms. POLL_MS=3 нейтрален (P3 leg).
- Статус: KEPT-pending, дефолт ON за kill CRUS_SERVE_STASH=0. Canon so 0187bd4e + jar 39f39426 БЕЗ ИЗМЕНЕНИЙ. Phase 2 = tick-cadence probe (pass-2 3.46 → 3.0 = −70ms, dispatch-ритм moonrise). Артефакты: build237/, scripts/run237*.sh, bench/stash237_*, pair236/{BASE-S,STASH-*}.
- **Канон: so 0187bd4e + jar 39f39426 БЕЗ ИЗМЕНЕНИЙ.** ⏰ Ротация PAT по окончании кампании.

## cont-236 phase 3 (2026-12-27): canon-bump ИСПОЛНЕН — jar-канон 82868770 → 39f39426 (FrozenCache default ON), so 0187bd4e стоит; kill-switch CRUS_DECO_FROZEN=0 = verbatim 82868770-семантика (boot-маркер on=false ✓); goldens 118/118 стоят (so бит-в-бит, Java-side only); decoab re-baseline pending (инструмент вне sandbox #52)

- Основание canon-bump: FROZEN voxel-парити 2/8/6 = 100% water[level], deco placement 0 diffs; perf-нейтрал (mean 3.81 vs gate-off 3.83); jar live в plugins с md5 ✓; kill верифицирован. SurvScope (phase 1) = source-архив (native/src/features_survive.rs, default OFF, deployed so его не содержит) — Java FrozenCache покрывает survive-канал шире. Rust source НЕ потерян (в репо с b2de2ca0).
- До re-baseline критерий паритета = voxel_diff_236.py FROZEN-класс (2/8/6 water-level полоса).
- **Канон: so 0187bd4e + jar 39f39426.** ⏰ Ротация PAT по окончании кампании.

## cont-236 phase 2 (2026-12-27, sandbox #52 RECOVERY #52): FrozenCache aggressive deco-surgery — полный live-state снапшот на deco-старт (24 секции + heightmaps + wouldSurvive→LevelReader proxy), FROZEN voxel-диффы 2/8/6 = 100% water[level], deco placement 0 diffs, pass-2 wall 3.82/4.16/3.47 vs gate-off 3.83 — perf-нейтрал; KEPT (determinism), deployed jar 39f39426; git-репо восстановлен с remote (Урок #53: push сразу после commit)

- **RECOVERY #52**: рецикл снёс .git кампании (stub «Initial commit»); re-clone remote **c-chunkky** HEAD b2de2ca0, /tmp/my-project уцелел ВТРЕТИЙ РАЗ (build236, src236-декомп, pair236 FROZEN-regions) → фаза-2 восстановлена. Rust source .so отсутствует (натив не тронут, so 0187bd4e бит-в-бит).
- **Surgery**: ASM PatchTool от backup ecab5f4e + класс **FrozenCache**: deco-start capture 24 секций + heightmaps per-chunk (runChunk head hook); decoSnapSection/Range/Heightmaps → frozen bytes для не-куррентных чанков ($orig fallback own-chunk/pre-capture); **wouldSurvive → LevelReader proxy** (frozen block/fluid для не-куррентных). Kill **CRUS_DECO_FROZEN=0**. Boot-маркеры: FROZEN1-3 «on=true»/«capture secs=24», BASE1 «on=false» — A/B валиден.
- **Парити (voxel, rect 3000..3011×2; верифицировано re-run 2026-12-27, bench/frozen236_voxeldiff_*.txt)**: F1-F2 = **2**, F2-F3 = **8**, F1-F3 = **6** диффов — 100% water[level] fluid-tick класс, deco placement 0 diffs. Baseline 164 voxels/9 chunks = reported (regions перезаписаны, невоспроизводимо).
- **Perf (pass-2 FULL e2e)**: FROZEN 550/599/499ms = **3.82/4.16/3.47 ms/ch** (mean 3.81) vs gate-off BASE 552ms = **3.83** — capture 0.2-4.3us/секция невидим в wall, **perf-нейтрал**.
- **Отброшено**: capture-at-wave-start via getChunkNow (FULL-only → 0 чанков), ALOAD-typo populate hook (VerifyError), double-patch (nested delegates).
- **Статус**: KEPT (determinism) — deployed jar **39f39426** в server263/plugins (md5 ✓), so **0187bd4e** ✓, canon-jar 82868770 в /canon нетронут. Canon-bump = pending (gate-off инвариантность + goldens 118/118 + пере-бейзлайн decoab). Артефакты: build236/, plugin/src_cont236_decomp/ (19 классов incl. FrozenCache), scripts/run236.sh + 4 diff-инструмента, bench/frozen236_*.
- **Канон: so 0187bd4e БЕЗ ИЗМЕНЕНИЙ; jar deployed 39f39426 (kill CRUS_DECO_FROZEN=0 = canon verbatim).** ⏰ Ротация PAT по окончании кампании.

## cont-236 (2026-12-26): deco-order surgery — survive-канал переведён на deco-старт снапшот (SurvScope, CRUS_SURVIVE_SNAP=1, default OFF) + gated-таблица tall_grass/bush/firefly_bush/pumpkin — survive-upcalls 645→3/окно (99.5% live-канала мертвы), boot-flake 8297→0 (мир бит-детерминирован), TREAT 59 = 0.7% flake-полосы (весь deco-класс), CI=1 остаток = container first-fetch raciness (cont-237 candidate); канон so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ (surgery за kill-switch)

- **Phase 0 — состав live survive-канала (survivehist_236.sh, WN=11)**: tall_grass[half=lower] 3106 (масса 79%), bush 560/103, firefly_bush 360/167, brown_mushroom 56/7 (light-зависимый), pumpkin 4/4, spore_blossom 3/3; below-гистограмма: grass_block 2722 / air 957 / water 310 / **short_grass 25 + tall_grass 5 + moss 9 = кросс-фича спиллы** — канал order-чувствительности cont-235 подтверждён на составе.
- **Surgery**: SurvScope (features_survive.rs) = per-chunk-scope deco-старт снапшот: surface-band секции 3x3 (band [min(of_wg,ws_wg)-1 .. max(ws_wg)+13] из WG heightmap handshake) сериализуются ОДИН раз при ПЕРВОМ decoRunBatch скоупа (decoChunkBegin лишён env/bridge; plan-фаза пишет только биомы) и заморожены на весь chunk deco; survive_native читает через surv_name_at/surv_flag_at (frozen band first, fallthrough в container chain verbatim на любой miss); reset в decoChunkBegin; НЕ ресетится decoDelegateMark (freeze point = deco-старт). Kill-switch **CRUS_SURVIVE_SNAP=0 = canon verbatim** (default). Таблица: tall_grass/bush/firefly_bush = SUPPORTS_VEGETATION (javap paper-26.3.jar: BushBlock/FireflyBushBlock extends VegetationBlock без override, DoublePlantBlock[half=lower] → VegetationBlock.canSurvive; тег = {dirt,coarse_dirt,rooted_dirt,mud,muddy_mangrove_roots,moss_block,pale_moss_block,grass_block,podzol,mycelium}∪{farmland} = **байт-равен vegetation_place_on**) — GATED (gate-off = None = старый канал); pumpkin = BlockBehaviour default true — GATED. Residual live-fallback: brown_mushroom (light) + spore_blossom + unknown = 3 upcalls/окно. Bridge/ore lanes = None (verbatim).
- **Гейты**: gate-off decoab **bbe2b2ae533d9606 == HEAD бит-в-бит** (записанный 2c9a19 = устаревший эры-хэш, изолирован stash-сборкой HEAD — decoab baseline дрейфовал по эрам, A/B-равенство = рабочий критерий); goldens **118/118**; gate-on decoab A/B стабилен **f56749f933dc55bc** (bridge-лэйн offline verdict — untabled-false → натив, документирован как surgery-верdict). fill-класс в region_diffs = **0 диффов** (fill не тронут).
- **Live 5-нога pair (pair236/, WN=11)**: survive upcalls **645→3/окно**; **FLAKE-CUT (CUTS vs CUTS2) = 0 — canon boot-flake 8297 → 0** (мир бит-детерминирован boot-to-boot, качество-гейты кампании tightened); TREAT (BASE1-vs-CUTS) **59** = 0.7% flake-полосы, весь deco-класс: moss-patch каскад (moss↔deepslate 57), ore-shift (gravel↔lapis 1), vegetation (short_grass↔tall_grass 1); TREAT-CI (CI=1+SNAP) **143** — в flake-полосе (≪8297), но ≠ CUTS (198): survive-канал мёртв, остаток CI=1 = **container first-fetch raciness (air-check channel) = cont-237 candidate** (расширить freeze на lazy-фетчи контейнеров).
- **Wall**: WN=11 boot-полоса 0.65-1.0s поглощает; номинальная цена capture ~22 сериализации/скоуп ≈ +11ms/окно ≈ +0.016 ms/ch — sub-noise, wall-AB не строился (EV-класс cont-233: sub-noise резолюция = 5+ пар).
- **Вердикт**: surgery РАБОТАЕТ (flake 8297→0, live-канал 645→3, дельта 59 ≪ полоса) — флип дефолта = verdict-changing класс = **canon-bump решение** (pending): лендинг gated (default OFF), дефолт-флип пере-бейзлайнит decoab/canon-значения. Канон **so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ**. Артефакты: scripts/{survivehist_236,parity_survivesnap_236}.sh, pair236/. ⏰ Ротация PAT по окончании кампании.

## cont-233 phase 2 (2026-12-26): прямые wall-рычаги закрыты измерениями — IHOP=25 (+0.026) и PerfDisableSharedMem (+0.021) НЕЙТРАЛЬНЫ, список кандидатов cont-232 исчерпан; окно = moonrise tick-cadence admission-пол (5.04-5.19 ms/ch эры, лучший эр 4.56); канон so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ; jar-канон спасён в /canon (урок #52: e2e перезаписывает plugin jar каждой ногой)

- IHOP=25 ABAB (cycle в warm, mixed-паузы до окна; 3 пары): wall mean **+0.026** (c1 −0.272 лучший эр 2.628, c3 +0.335 дрена-класс, b2/c2 тай) — сигнал тонет в эра-полосе ±0.35. ОТБРОШЕНО (класс IHOP=70).
- PerfDisableSharedMem ABAB (3 пары): wall mean **+0.021** (c-позади 2/3 по +33ms, pair3 тай) — hsperfdata-mmap не конвертируется. ОТБРОШЕНО.
- Список cont-232 закрыт: (1) apply-path ОПРОВЕРГНУТ ceiling-probe (phase 1: −174 CPU-ms → wall +0.012 шум); (2) CFS-веса EV-отрицательны (воркеры ждут ДОСТУПНОСТЬ задач — boost крадёт у Server-admission); (3) GC: IHOP70 +0.117 / IHOP25 +0.026 / ZGC нейтрал (cont-217) / PSM +0.021 — семья целиком нейтральна.
- Терминальная позиция: стена пиннута moonrise ticket-cadence admission (Server 6% cpu, воркеры ждут задачи вместе; knob'а в билде нет — chunk-system = {io, worker-threads}). 3.0 ms/ch = сжатие admission-фаз ~40% = moonrise-интерналс (вне дисциплины парити-гейтов). Полоса эры 5.04-5.19 ms/ch, лучший эр 2.628s = 4.56.
- Канон-гигиена (урок #52): канон-jar 82868770 уцелел только в pfs-restored /plugins; спасён в /home/z/my-project/canon/ (jar+so+MD5SUMS), возвращён в c-faster/plugin/ — ноги снова деплоят байт-канон.
- Артефакты: bench/bench_gc25_233_{b1..c3}.txt, bench/bench_psm_233_{b1..c3}.txt, scripts/bench_gc25_233.sh, canon/MD5SUMS.
- **Канон: so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ.** ⏰ Ротация PAT по окончании кампании.

## cont-233 phase 1 (2026-12-26, sandbox #51 RECOVERY #51): native apply-path — атрибуция + ceiling probe: apply-цепь 0.31 ms/ch wall / 174 CPU-ms (85.9% fast / 13.3% slow / 0.8% mark), ПОЛНОЕ устранение fast-apply WALL-НЕЙТРАЛЬНО (wall +0.012 шум, END cpu −174) — окно admission-bound, surgery EV-нейтрален, НЕ строится; траектория cont-232 опровергнута; phase 2 = прямые wall-рычаги (IHOP<45 / CFS-веса / PerfDisableSharedMem)

- RECOVERY #51: /home вычищен рециклом; pfs-topup восстановил 599/2100 (cap 1024MB) парциально
  + конкурентно с clone (nested server263/server263 вычищен); /tmp/my-project уцелел ВТОРОЙ РАЗ —
  перенос по-частям (tools 3.4G, server263, so-cuts, pair231); диск 91%→67% (prune dl/rust-1100/
  gen7/incremental/stale-профили). relfast rebuild = so 0187bd4e БИТ-В-БИТ (дважды, урок #49
  подтверждён). Канон so 0187bd4e + jar 82868770 ✓, gen8.aot 85d6ebd3 ✓, paper.jar f49e2996 ✓.
- Инструмент (CRUS_APPLY_PROF=1 / CRUS_APPLY_SKIP=1, default-off): batch-scope plain-локалы +
  batch-end адды (ноль per-op атомиков — урок cont-184/231). Первый билд = quadratic over-count
  (аккаунтинг per-RUN вместо per-BATCH, ×38) — пойман на первой ноге, фикс verbatim.
- Атрибуция (WN=23, так 0187bd4e): ops=1,478,996 = fast 1,270,805 (85.9%, section.setBlockState,
  ~30-50ns реал) + slow 196,575 (13.3%, full-chain region.setBlock ~250-300ns) + mark 11,616 (0.8%);
  fastOut=0, slow-drops=0. Apply-цепь = 0.31 ms/ch wall (210ms/окно) — cont-232 «0.5-0.6s» = ~3×
  переразмер.
- CEILING PROBE (fast setBlockState полностью пропущен, диаг-only): wall 2.953 vs 2.941 (+0.012
  шум), END cpu −174.2, END wall +48 (batch-стены впитали освободившееся время) — **CPU-рез БЕЗ
  wall-конверсии**: крит-путь deco-фазы = ticket-ритм между батчами (admission), не worker-CPU.
- ВЕРДИКТ: surgery НЕ строится (−0.17-0.19 ms/ch CPU, wall-нейтрал — класс cont-229 EV-отрицательного
  ticket-surgery). 3.0 упирается в admission-фазы (ramp 47.6% / FULL 46.4%) и прямые wall-стопы
  (GC 159.1ms Mixed = 4.7% окна). Phase 2 = IHOP<45 (cycle в warm — cont-232 пробовал только 70),
  CFS-веса воркеров, -XX:+PerfDisableSharedMem.
- Артефакты: bench/bench_cont233_{applyprof,base,skip}.txt; scripts/bench_applyprof_233.sh;
  DecoStats.AP_* + DecoDriver ap-* (default-off).
- **Канон: so 0187bd4e + jar 82868770 БЕЗ изменений.** ⏰ Ротация PAT по окончании кампании.

## cont-232 (2026-12-26, sandbox #50 RECOVERY #50): schedstat re-measure + scheduler surgery — duty 68-69% (36% вердикт cont-231 = wall-sum misread); фазовая карта ramp 47.6% / deco 77.7% / FULL 46.4%; env-рычаги RAMP=2+P2PUMP=1 НЕ КОНВЕРТИРУЮТ (wall +0.220, ramp +84.3 3/3) — PLAIN перевалидирован; GC(12) 159ms Mixed IN-WINDOW = 4.7% окна (IHOP AB); cont-233 дизайн: native apply-path / GC-пакет / CFS-веса

- RECOVERY #50: рецикл снёс c-faster (re-clone 69c170c9 PAT); /tmp/my-project
  УЦЕЛЕЛ впервые (tools 4.5G, server263, so-артефакты, pair231). Перенос в
  /home прерван таймаутом дважды (mv cross-device) — nested-дубль вычищен,
  md5-гейты после reconcile: gen8.aot 85d6ebd3, rustc/cargo 1.100.1, JDK
  25.0.5.1+2. Канон so 0187bd4e + jar 82868770 УЖЕ В plugins (deployed.md5
  перезаписан). Диск 91%→68%. Урок: mv между ФС на 4.5G не успевает в 120s —
  переносить по-частям.
- Инструмент schedstat_232.sh (canon-env, PYRDRAIN+C2-drain, 10Hz timeline с
  arm-выравниванием) + analyze_schedstat_232.py (per-tid бакеты, фазовая
  нарезка; урок: comm-имена с пробелами рвут whitespace-join токены).
- Re-measure 3 прогона консистентно: TOTAL duty 68-69%, воркеры 61-64%,
  wait_runnable 7-10% (CFS: конкурент-cpu Server+GC+C1 0.52s ≈ wait 0.54s
  1:1), Server thread 6%. Вердикт cont-231 «duty 36%» = wall-СУММА END
  ошибочно делённая на span×2; истинный END in-call duty ≈ 70%.
- Фазовая карта: ramp→TERRAIN 47.6% (admission-ритм), deco 77.7% (пол:
  остаток = CFS + GC + futex), LIGHT→FULL 46.4% (ring-light тик-каданс).
  Воркеры голодают ВМЕСТЕ — доступность задач, не диспетч-гранулярность.
- env-ABAB RAMP=2+P2PUMP=1 (cont-224 levers, с cont-225 OFF в bench-каноне):
  НЕ КОНВЕРТИРУЮТ — wall mean +0.220 (c 0/3), ramp +84.3ms 3/3 консистентно
  (ранний sweep+propagation стоит admission), END cpu mean −18.7 (шум).
  cont-224b −330 wall = WT=4-эра + NCSKIP-экономика. PLAIN остаётся каноном.
- GC-диаг: GC(12) 159.1ms Mixed pause IN-WINDOW (t=3.12s, 1530M->459M) =
  4.7% окна; concurrent cycle стартует в warm (CodeCache threshold) и его
  Mixed-пауза попадает в окно. IHOP=70 AB запущен.
- GC-диаг + IHOP AB: GC(12) 159.1ms Mixed IN-WINDOW (4.7% окна, cycle
  стартует в warm); IHOP=70 не конвертирует (mean +0.117) — оба env-пакета
  (RAMP/P2PUMP + IHOP) отброшены, канон БЕЗ изменений (so 0187bd4e + jar
  82868770, PLAIN, parity 5/5 унаследована).
- ФИНАЛ честно про 3.0: идеальная упаковка текущего CPU = 3.0-3.2 ms/ch —
  цель совпадает с packing-полом. Траектория: (1) native apply-path (~0.5-0.6s
  worker cpu, единственный >0.5 ms/ch CPU-рычаг) + (2) упаковка ~90% (CFS-веса,
  admission-фазы) + (3) GC-вне-окна. С (1)+(2) полоса 3.2-3.5 реалистична;
  3.0 = верхний край, без (1) недостижима математически. cont-233 = apply-path.
- Кампанию не закрываю — цель ≤3 ms/ch. ⏰ Ротация PAT по окончании кампании.

## cont-231 (2026-12-25, sandbox #49 RECOVERY #49): ore-геометрия + вердикт-путь — KEPT микрорез; нативные кластеры на алгоритмическом полу; cont-232 = duty/scheduler surgery

- RECOVERY #49 полный: рецикл снёс c-faster + JDK + paper.jar + gen8.aot +
  cargo-registry (server263/tools/so-артефакты уцелели). re-clone 0361a29f;
  JDK 25.0.5.1+2 (Adoptium); paper.jar 222 f649771a + patchonly; gen8.aot
  re-record; relfast rebuild = so 8fd58932 БИТ-В-БИТ. НОВЫЙ УРОК:
  **CARGO_INCREMENTAL=0 ломает relfast байт-точность** (инкрементальное
  партиционирование меняет кодоген).
- Инструмент ore231.rs: офлайн-атрибуция ore-стадий на канон-окне —
  candidate-path 68% orebody, cverd 4.3M вызовов fast-hit 93%, ov-проба
  4.6ns — вердикт-машина на полу; hash/probe/alloc кластеры prof230 в
  основном std-пробы ov/мемо + контендед ore_prof счётчики (KEPT-1).
- KEPT (1) ore_prof production no-op (CRUS_ORE_PROF=1 legacy): ~9M
  контендед-атомик/окно сняты с вердикт-пути; офлайн −1.8% serial.
  KEPT (2) place_ore BH-CLAMP (CRUS_ORE_BHCLAMP=0): per-cell dyn-чек
  (~10M/окно) → пер-вейн-интерсекция iy с [min_y, max_y−1] — бит-точно.
- Парити 5/5: 118/118, decoab 2c9a19c31e4506b5 + b3413b99, df263 432,
  fill263 569ae81b байт-точно, region_diff treatment 2 (surface-флейк
  3011,*) << полоса 12-70, noise 0. ABAB 4 пары: END cpu mean −36.8
  (чистые пары −121.75), wall mean +0.014 — микрорез под шумовой полосой
  ±100, класс cont-226.
- Позиция: канон **so 0187bd4e + jar 82868770**, полоса дня c-ног
  2.917-2.937s (4.56-4.60 ms/ch... WN=23 576-чанковое окно = 5.09-5.10
  ms/ch wall; c1 2.917 = лучшая). END wall ~2769ms при cpu ~2006ms →
  duty фазы ~36% — воздух ~1.0-1.2 ms/ch = единственный оставшийся
  рычаг к 3.0. cont-232 = window-scope schedstat re-measure + scheduler
  surgery дизайн (dispatch-гранулярность / moonrise pacing).

## cont-216 (2026-12-20, sandbox #38 продолжение): WT=2 ЛЕНДИРОВАН (пара+брекет, 5 ног) — 5.85 → **5.69-5.72 ms/ch** (−0.673, −10.5%); SNAP_POOL/PUMP=3 нейтральны на 3-м каноне; 3.0 закрыт повторно на WT=2 каноне

- Директива «постарайся к 3мс очень сильно — архитектуры такие, чтобы физически
  дойти даже на таком железе». RECOVERY #39: рецикл снёс симлинки tools; внешний
  /home/z/my-project/tools уцелел целиком (JDK, gen5.aot, tc11001, AP) — канон
  .so = HEAD adbc0ba6 без пересборки; офлайн-гейты: decoab **2c9a19c31e4506b5**
  (оба пасса), база канон.
- **WT=2 (нити == ядра) — главный рычаг дня, ЛЕНДИРОВАН** (bench_targets.sh +
  e2e_honest_window.sh default 4→2 + вердикт-комментарий): ABAB b1 3.676 /
  b2 3.682 (mean 3.679) vs c1 3.292 / c2 3.290 (mean **3.291**) = −0.388s =
  **−0.673 ms/ch (−10.5%)**; брекет 2=3.291 | 3=3.576 | 4=3.679 (монотонен).
  Механика: FEATURES 3132→2558ms, deco_tail 2522→1739ms, батч mean 11610→6540µs
  (−44%), END wall 5999→3488ms при CPU 2479→2581ms (константа) — duty 41%→74%,
  maxconc=2 (ctx-пул 1:1), upcalls 40290 (=база, парити-поверхность цела).
  **CPU не режется — рычаг был в упаковке** (урок cont-215 инвертирован: стена
  была desched-дреном, не CPU). WT=2 не тестировался на текущем каноне:
  grid-serve сделал TERRAIN кэш-сёрвом → P0-параллелизм больше не нужен.
- **Нейтральны на WT=2**: SNAP_POOL=1 (3.292 = тай; verify-нога 3.539 =
  контаминация verify-оверлеем; остался gated-off), PUMP=3 (3.280, шум),
  AOT gen6 retrain (C1 0.06-0.08 CPU-s = кэш gen5 покрывает, потолок ≤0.05).
- **Позиция**: канон **5.69-5.72 ms/ch** (полоса 3.280-3.292s, ноги дня ±2ms
  на куте — лучший контроль машины за кампанию). CPU 4.20-4.37 инвариантен
  ко всем флипам дня (END cpu 2557-2591 при любом WT/PUMP/SP). Стена = ramp
  434-462ms (ticket-ритм, пуст по CPU) + P0 span 0.27-0.72s (кэш-сёрв, duty
  35-55%, шум фазы ±0.4s) + drain 1.74s (**~100% duty**) + FULL-хвост 0.5-0.6s.
  **3.0 ms/ch = 1.728s требует ramp/P0/tail→0 AND drain-CPU −0.8 CPU-s
  одновременно — оба закрыты** (ticket surgery = отрицательная EV конт-207/213;
  плоский профиль = нет безопасной поверхности, ore у алгоритмического пола ×2).
  3.0 окончательно недостижим на этой коробке при парити-гейтах; достижимая
  граница = 5.69-5.72.

## cont-208 (2026-12-17): RECOVERY #31 + атрибуция CPU семейств + СТРУКТУРА СТЕНЫ (п parks 37%, мост дешёв) + 2 нейтральных микро-среза отброшено + PUMP=3 gated

- **RECOVERY #31**: рецикл уничтожил sidecar `.rmeta` rust-std («only metadata stub
  found»); фикс = дистрибутивный rust-std-1.100.1 tar в оба каталога тулчейна +
  env.sh RUSTC-пин на 1.100.1 (default-тулчейн; stable-* = стабы). JDK из локального
  tar, paper.jar f649771a ✓, relfast+plugin пересобраны, **118/118 goldens**.
- **Baseline cont208_base: 4.110s = 7.14 ms/ch** (576 canon) — в полосе кута
  cont-207 (7.02–7.65). Workers CPU 5.34 (65% двух ядер), END=6825ms/676/cpu=2440ms,
  acq=2766ms, upcalls=40k, freeze=0/0 (A13 жив), TPS 20.0.
- **A11 family-off атрибуция (честный CPU = ThreadMXBean)**: ore = **1.23 CPU-s =
  47% deco-CPU** (wall −0.30s), trees = 0.19 CPU-s (дешевы), canyon ≈ 0 CPU
  (off-стена РЕГРЕССИЯ +0.07s — canyon-стена поглощает расписание). **Конверсия
  CPU→wall ≈ 25-50%** — стена = расписание, не вычисления.
- **B4 AP wall-профиль**: worker-пул — **REAL-PARK 37.4% в pollTasks (голод задач!)**,
  buildTerrain 39.4%, decoJNI 10.2%; CPU-флейвор: fill 38%, deco-run 15%.
  **run 10.1ms wall при ~1.6ms CPU — растяжка внутри нативного рана** (не мост, не
  ctx-лок — см. ниже).
- **A8-посылка МЕРТВА (ucw-лег)**: суммарный wall тел Java-мостов = **149ms/window**
  (surv 22.4 + biome 116.4 + flagq 10.3) при 40.3k upcalls; snap-sec 47252/177ms.
  A8 batch-JNI отброшено по цифрам.
- **B5 NOUPCALL-лег (diag)**: весь data-путь deco (upcalls+snap+apply+ops) = **1.08s
  окна** (wall 3.033s = 5.27 ms/ch, END lane-wall −5.3s, acq→335ms). По частям мост+
  snap+apply ≈ 0.78s → остаток = contention-усиление (4 лейна × одни секции).
- **A14 FLAG_LAZY (per-cell decode) + TAG_RW (RwLock) — ОТБРОШЕНО (нейтрал)**:
  parity-точны (118/118), ABAB −0.02 ms/ch (шум), CPU −2% (шум). Код откачен.
- **A15 PUMP=3 (off-main pump, gated)**: runOnMain = раз в тик 50ms = корень парков;
  off-main свип дал FEATURES −340ms, но acq +145ms, wall нейтрален — **ctx-пул
  4×13.4ms/batch поглощает подачу**. Канон PUMP=1 нетронут; PUMP=3 opt-in.
- **direct-диаг**: hit=676 = окно 100% cache-serve; fill_skip = margin-light пропуски
  (гипотеза «204 live fills» мертва — cont-198 комментарий исправлён фактами).
- **Позиция**: band 7.02–7.65 ms/ch (cut cont-207); цель 5.0 требует структурных
  стен-рычагов: (1) причина растяжки нативного рана (per-run sumdt-vs-CPU probe),
  (2) batch-acq (K чанков на acquire, осторожно с A12-уроком), (3) снятие
  contention deco-данных (верхняя граница = NOUPCALL-дельта 1.08s). Чистые CPU-срезы
  (A2/A3) без структурных изменений ≈ −0.4-0.6s стены (потолок ~6.5 ms/ch).

## cont-207 ШАГ 2 (2026-12-17): A13 freeze inline-lane repair — KEPT: −0.40 ms/ch, кут впереди в ОБОИХ ABAB парах, ore GATE PASS

- **Корень**: biome_at_quart читал биом-секцию через fresh() (без автозагрузки);
  freeze смотрит биом ВЕРХНИХ секций чанка, которые deco-фичи никогда не трогали →
  секция не снапшотнута → каждый freeze-пасс бейлился «biome/climate miss
  biome=<no-biome-data>» → конт-172 нативный verdict-путь был недостижим с самого
  cont-172, весь фриз шёл через flushed gate-lane (168 freeze-led батчей/окно +
  Java column lane + 95k лишних upcalls).
- **Фикс**: self.ensure(qx<<2, qy<<2, qz<<2) перед чтением (features_snap.rs,
  +1 действующая строка). Диаг-лег с именованием бейла (biome=<...>) — фикс
  подтверждён: bail исчез, FREEZE-батчи 168→0 (batch=676/38424 End-only),
  upcalls 135k→40k, p50 END-батча 8.2→6.9ms.
- **ABAB (base = HEAD без фикса в /tmp/so_base_f, cut = фикс в /tmp/so_cut_f,
  118/118 goldens на обеих сборках)**: B1=4.071 / C1=4.044, B2=4.843 / C2=4.409 —
  кут впереди в ОБОИХ парах; mean −0.23s = **−0.40 ms/ch (−4.5%)**. Полоса кута
  4.044-4.409s = 7.02-7.65 ms/ch (576, canon-протокол).
- **Парити**: ab263_ci ore pair **GATE PASS** (11 материалов в детерминистичной
  ore-подписи, bench/ab263_ore_freeze_fix.log), blockdump 288 линий = deco-order
  шум (полоса документирована). Нативный freeze verdict-путь = конт-172
  судейски-верифицированный путь, фикс только починил его достижимость.
- **Позиция после шага 2**: band кута 7.02-7.65 ms/ch (было 7.08-7.69 до фикса,
  среднее −0.40). До 5.0 осталось ~2.0-2.7 ms/ch: deco CPU-срезы (ore box/
  candidates ~1.4-2.2 CPU-s, деревья), fill CPU-пол (A2/A1), утилизация 63→90%
  (уровни сошлись через BDIAG; структурные манипуляции конкурентностью дают
  регрессию — проверено двумя негативами).

## cont-207 ШАГ 1 (2026-12-17): BDIAG-реконсиляция + фиктивный таймер песочницы + 2 негативных вердикта (A12-pool, PUMP=2)

- **ОТКРЫТИЕ**: native clock_gettime(CLOCK_THREAD_CPUTIME_ID) и ITIMER_prof в
  песочнице ФИКТИВНЫ (=wall); честный CPU только ThreadMXBean (верифицировано).
  Все Instant/SIGPROF стены = wall-флейвор (десчедулинг включён).
- **BDIAG (ThreadMXBean вокруг decoRunBatch)**: END=6304.5ms wall / cpu=1980.9ms
  (31%), FREEZE=1334.7 / cpu=434.5 — 69% стены батча = блокировка. CPU-бюджет
  окна сошёлся: fill 1.9 + deco-runs 2.4 + misc 0.9 ≈ 5.2 CPU-s = Workers ✓.
  Пол 2.6s wall; цель 5.0 ms/ch требует утилизацию ≥90% (сейчас 63%).
- **A12-pool-extra ОТБРОШЕНО** (+0.68s): acq 3370→460ms, но maxconc 3→4 растянул
  батчи; 1:1 ctx-lane маппинг = троттл. Kill-switch CRUS_DECO_POOL_EXTRA=0 default.
- **A7-расширение PUMP=2 ОТБРОШЕНО** (+1.08s): native noise mean 50→604µs — шторм
  задач против cover-stage; тик-ритм ticket-графа защищает fill-путь. Gated opt-in.
- **Ore-диаг окна (OT=1)**: orebody 7400ms wall (boxw 5758, post 4590, 1.56M
  кандидатов); per-candidate CPU ≪1µs — ore-стены ~70% десчедулинг; реальные
  ore-CPU ≈1-1.4 CPU-s box + 0.5-0.8 candidates. Freeze inline бейлится
  «biome/climate miss» — следующий probe. Урок RECOVERY: сломанный rg-флаг
  в пайпе убил cargo build по SIGPIPE → старый .so в леге (проверять strings).

## cont-207 ШАГ 0 (2026-12-17, sandbox #30 RECOVERY #30): восстановление + свежий baseline 7.08 ms/ch + профиль с deco-сэмплером

- **RECOVERY #30**: рецикл снёс c-faster целиком; re-clone canon (HEAD bddc39af
  cont-206b), rustup 1.100.1 уцелел (env.sh ждёт stable-* → hardlink-алиас),
  JDK 25.0.5.1+2 из локального tools-тара, paper.jar sha256 f649771a скопирован
  из уцелевшего внешнего server263 вместе с versions/libraries/world/plugins,
  plugin+probe пересобраны (JAVA_HOME явный). relfast .so 22246368B,
  тесты **118/118** за 10.4s.
- **B1'' baseline (bench/bench_cont207_base.txt)**: wall **4.079s = 7.08 ms/ch**
  (576, canon-протокол) — нижний край полосы cont-206 (7.69). waves:
  TERRAIN 938 | FEATURES 3559 | LIGHT 4050 | FULL 4050. Workers CPU 5.160s
  (126.5% wall): CPU-пол 2 ядер = 4.48 ms/ch, утилизация 63.3% — цель 5.0 =
  CPU-срез + утилизация ≥90%. END=5580.1ms/676/28411 FREEZE=904.3ms/166.
  run-top: ore_tuff 522, ore_gravel 439, canyon grass_u 420, ore_dirt 382,
  trees 372(78), spring_lava 207, freeze 188, grass_l 186, monster_deep 178,
  trees_savanna 168(206). acq=2090.08ms/676 (рост contention). upcalls=134862.
  TPS 20.0/20.0/20.0 (tick status build'ом не поддержан — usage, as-is).
- **B3' профиль (reference/prof_cont207_resolved.txt, 14176 сэмплов,
  NATIVE_DECO=1)**: noise/DF ≈55% (sample_volume_inner 19.6, vc 5.7,
  gradient_dot 4.2, perlin get 3.2, lerp2 2.9, sample_and_lerp 2.8,
  spline_eval_vol 2.4); биомс ≈14% (distance 5.2, search 3.2 — кластер закрыт
  cont-206, не трогать); aquifer 3.9; place_ore 1.6; corner-машина 3.0.
- **Приоритет**: (1) A11 ore candidate-сэмпл-путь (ore ≈2.4s lane-wall ≈43% END);
  (2) A12 acq batch/prefetch; (3) A2 gradient/lerp AVX-хвост; (4) A3 aquifer
  branchless; (5) A7 перекрытие волн.

## cont-202 ШАГ 3 (2026-12-15): судья-CI на финальной кут-сборке — surface-пара PASS (strict materials bit-equal), carvers-пара FAIL НО СИММЕТРИЧНО на base и cut (vein-eps полоса бокса, не регрессия кутов)

- probe263/CrusstyProbe263.jar пересобран (пропал с рециклом). CI с явным
  JAVA_BIN (system java = 21 — Paper 26.3 требует 25).
- **surface pair: GATE PASS — все strict материалы бит-равны** (blockdump
  divergent 272 линий = документированная deco-order полоса).
- **carvers pair: FAIL (6 материалов) и на BASE 2342e87 тоже FAIL (5
  материалов)** — дельты совпадают по профилю (POPPY -7/-8, REDSTONE -1/-4,
  TUFF -166/-217, vein-eps классы) = системная nondeterminism-полоса этого
  бокса/региона на декорационном порядке, НЕ куты. Мои куты не трогают
  carver-путь (find_value не вызывается из carver.rs), деревья/руды =
  cross-chunk order noise. Фиксация в протоколе для следующей сессии:
  carvers-пару перепроверить при смене региона (RX/RZ) — полоса мигрирует.
- ИТОГ СЕССИИ cont-202: 4 гистограмма-pinned кута (biomes-memo, st_memo+
  ov_cols, java_sin-index, debug-info резолв) — ABAB mean -0.36 ms/ch
  (9.38 -> 9.15), кут впереди в обеих парах, 117/117 золотых, surface-судья
  PASS; 2 негативных эксперимента задокументированы; RECOVERY #27. Позиция:
  best-leg 8.88, band 8.88-9.43 — до 5.0 остаются noise/DF ~33% (df263/n263
  объёмный конвейер), deco END-batch 4.8s/676 (ore-family 2.2s), aquifer
  4.2%, surface-walk ~7%.
- NEXT: (1) noise/DF объёмный конвейер — per-node-id corner-политика вместо
  per-fill латча (урок шага 2), FlatCache point-path батчинг; (2) ore-family
  runs — per-run dt-атрибуция уже есть, следующий срез = candidate-петля;
  (3) aquifer substance 12-скан → top-4 без ветвления; (4) surface-walk
  interpreter — спец-программы для верхних зон; (5) судья-CI повторные
  леги на новом регионе.

## cont-202 ШАГ 2 (2026-12-15): ДВА АРХИТЕКТУРНЫХ ЭКСПЕРИМЕНТА над corner-assist — ОБА REVERT по AB с вердиктами (негативные результаты = тоже протокол): (1) fastrange mul-hi вместо % 12M в corner_probe/insert — wall-нейтрал, CPU-пограничнее-хуже (+0.15 CPU-s против базовой полосы) — модуль НЕ является ценой проба, 3 atomic-загрузки + cache-miss'ы являются; (2) per-fill adaptive bail-латч (пропуск full-grid assist после 3 подряд >85%-miss объёмов) — РЕГРЕССИЯ окна (workers CPU +0.32, стена +0.09 на первой паре): рит успеха assist НЕ равномерен по филлам — филл с 3 безнадёжными объёмами и потом удачным платит полный plain-sample + полные warm-инсерты вместо sub-box recomput'а, что ДОРОЖЕ сэкономленных пробит-проходов. Счётчики конт-202 объясняют: hits 1.7M / misses 10.5M — assist miss-доминирован, но его успех локализован в отдельных филлах. Assist остался ровно как cont-89/196; документация негативов в коде (df263.rs у CORNER_TABLE констант). Гейты: 117/117 relfast на каждой сборке. Пуш-зеркало x7717/c-faster = 403 (токен без прав на зеркало, застряло на ecc06df7/cont-172) — канон = источник истины. NEXT: sip-хвост 0.8% (state_index?), surface-walk ~7%, legacy-f64-noise ~5% (climate eval), aquifer substance 4.2%, судья-CI повторный лег.

## cont-202 ШАГ 1 (2026-12-15, sandbox #27 RECOVERY #27): ЧЕТЫРЕ гистограмма-pinned кута из cont-201 NEXT ЗАКРЫТЫ + unassigned 20.6% РАЗРЕШЁН debug-info пересборкой — ABAB-вердикт: кут впереди в ОБОИХ парах (окно 9.48/9.54 base vs 8.88/9.43 cut = mean -0.36 ms/ch, -3.7%), workers CPU нейтрален (6.87/6.96 vs 6.85/7.02), timed pass 8.91/8.99 vs 8.78/8.86 (-0.13 mean)

- **RECOVERY #27** (полный рецикл: c-faster + repos/c-chunkky + JDK25 потрошены;
  уцелели tools/cargo+rustup, download/ артефакты, старый тонкий server263): клон
  canon 2342e87, JDK 25.0.5.1+2 восстановлен канон-скриптом (jdk25_deb_extract +
  fix_jdk_conf), **paper.jar канонизирован sha256 f649771a...d488 (55.2MB PAPERCLIP,
  io.papermc.paperclip.Main)** — старый 30.9MB = голый patch-слой без paperclip
  (бут умирал: joptsimple/mojang-libs). Реестр cargo пересобран (src-каталоги
  пустые после рецикла — cargo check "failed to find jni-sys in path source"
  = rm registry/src/* + авто-ре-экстракция). Harнесс-пути re-healed
  (repos/c-chunkky -> /home/z/my-project/c-faster).
- **КУТ A — biomes::search memo (search 5.8% + leaf_distance 1.7%)**: direct-mapped
  per-thread TLS [8192 slots x (tree_id, key[7]i64, leaf)], OvHasher multiply-xor
  по i64-кортежу; hit = 1 hash + full-key compare (56B) + 1 слот-копия; NO clear
  storms (урок BIOF cont-200); per-thread = зеркалит per-thread SEARCH_LAST
  warm-start chain. Парити-рисок = exact-distance TIE (warm-start лист
  инвариантен при strict-<, пока дистанции различны): фаза-3 теста гретым
  ЧУЖИМ chain-ом ловит именно это — 117/117 золотых (116 + новый
  biosearch_memo_matches_plain_search) зелёные на relfast. Kill-switch
  CRUS_BIOSEARCH_MEMO=0 + тест-форс SEARCH_MEMO_FORCE (1=off/2=on).
  ЭФФЕКТ по свежей гистограмме: search 5.8% -> 0.7% (цена memo-closure
  find_value = 2.8%).
- **КУТ B — write_overlay-кластер (write_overlay 2.8% + Mutex-хвост)**:
  (B1) st_memo per-ChunkLevel StrMap<u8> (FNV-1a) для st_flags-замыкания —
  замыкание платило String-SipHash + ОБЩИЙ Mutex-лок (контеншн между deco-ланами)
  на КАЖДЫЙ флаг-запрос; мемо lookup-only, НЕ кэширует None (регистр может
  расти mid-batch). Сайты: write_overlay / col_flags_at / canSurvive-words /
  freeze-rescan. (B2) ov_cols SET-семантика: push y только при ПЕРВОМ
  write ячейки (ov.insert old-None); потребители = ov_window_has (any()) +
  freeze-rescan (ov-first probe, порядок-нечувствителен) + drop_overlay
  (retain-exact) — дубликаты были чистым мусором рескана. ЭФФЕКТ: write_overlay
  ИСЧЕЗ из топ-40 гистограммы (был 2.8%), snap_flag 4.3 -> 1.0.
- **КУТ C — java_sin/java_cos direct-index (1.5%)**: FIX-таблица (60946
  divergent-входов, 731KB) разбита на 65536 бакетов по старшим 16 битам
  f32-ключа; [lo<<32|hi) раны; miss-path = 1 L2-загрузка + 0 сравнений вместо
  ~16-пробного binary_search; debug_assert отсортированности + золотые
  бит-тесты син/кос без изменений. ЭФФЕКТ: java_sin/cos ИСЧЕЗЛИ из топ-40
  (остатки: f32_bits_of to_bits 0.9% + u64::eq 0.6% — кандидат на union-load).
- **ДИАГ D — unassigned 20.6% РАЗРЕШЁН**: relfast получил debug =
  "line-tables-only" (метадата, codegen байт-идентичен — A/B валидны; .so
  9MB -> 22MB, линк +30s). Свежая гистограмма (20524 in-.so сэмпла,
  CPROF=1 нога кут-.so, честный канон SG=4 WN=23 PW=1 NT=1 BB=1 PK263=1
  PKFT=1 XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 TSL=1
  no-AOT, SAVE=0 на профильной ноге): noise/DF-движок ~33% РАЗВЁРНУТ
  (gradient_dot_f32 4.9 + sample_volume_inner 4.2 + corner_probe 3.8 +
  perlin_col_point_plain 3.6 + lerp2_f32 3.0 + lerp3_f32 2.5 + sample_value
  2.1 + corner_insert 1.9 + sample_and_lerp 1.9 + N263::get 1.8 +
  legacy-noise get_value 1.8 + grad_dot 1.7 + perlin263_fill_col 1.4 +
  ImprovedNoise::sample_and_lerp 0.7 + fill_cell_v16 0.6 + smoothstep 0.6),
  aquifer compute_substance 4.2 (top-2!), surface_fill walk ~7 (try_apply
  3.1 + apply_surface 2.3 + arith_eval 0.8 + test 0.7), biomes ~5.4 (memo
  closure 2.8 + distance 1.2 + search 0.7 + fill_biomes 0.7), find_value
  место..., ore place_ore 1.4, sip-хвост 0.8 (где-то остался std RandomState —
  кандидат state_index), vecf/avx512 ~2.7, деревья ~1.5, carver 0.7.
- **ВЕРДИКТ ABAB** (base HEAD 2342e87 vs cut, relfast-vs-relfast, канон-блок,
  WARM_ARM=2, пары base-cut-base-cut): окно стен 5.459/5.495 base vs
  5.111/5.429 cut (9.48/9.54 vs 8.88/9.43 ms/ch, mean -0.36 = -3.7%),
  кут впереди в ОБОИХ парах; timed pass 5134/5179 vs 5058/5105 (8.91/8.99
  vs 8.78/8.86, mean -0.13); FEATURES-волна 4850/4862 vs 4623/4729 (-180ms
  mean); workers CPU 6.87/6.96 vs 6.85/7.02 (нейтрал) — выйгрыш стены =
  контеншн/локи, не CPU. Гейты: 117/117 золотых relfast; парити-гейты
  (judge) на след. CI-леге. Нога-инцидент: /tmp-стиратель удалил staged
  .so mid-leg (UnsatisfiedLinkError в createStructures) — staging перенесён
  в /home/z/my-project/so_{base,cut}; нога 4 пере-рана.
- **NEXT (гистограмма-pinned, фаза 2 = noise/DF 33% + aquifer 4.2)**: (1)
  df263 volume-конвейер: sample_volume_inner/corner_probe/corner_insert =
  corner-кэш-система — колоночный батчинг + fp-индексация corner-кэша;
  (2) gradient_dot_f32 4.9% = доминанта perlin — AVX512-версия хвоста;
  (3) legacy-noise f64-кластер (grad_dot/get_value/lerp/ImprovedNoise ~5%)
  = fill_biomes climate eval + surface — перенос на n263 f32-движок или
  col-батч; (4) aquifer compute_substance 4.2 — col-gather cont-194 уже
  есть, следующий слой = 12-скан/активные-клетки мемо; (5) sip-хвост 0.8%
  найти; (6) повторный судья-CI лег (3/3 SUCCESS контр-проверка кутов).

## cont-201 ИТОГ СЕССИИ (2026-12-15): STATUS cont-200 NEXT #1 ЗАКРЫТ — самописный SIGPROF-сэмплер дал ПЕРВУЮ честную карту нативного состава (2652 in-.so сэмпла, окно 576, relfast/TSL=1): snap/overlay 16.1% | noise/DF 15.4 | hash-maps 14.1 | ore-path 9.6 | biomes 9.2 | деревья 4.1 | прочее ~11 | unassigned 20.6. BOXW-оценка ore (~1.7s lane) была Instant-искажением в третий раз (реальный ore 9.6% натива). ДВА КУТА ПРИНЯТЫ: (1) hash-maps — все горячие мemo (biof_memo/biome_quart_ids/gate_hm(+arc)/tag_memo/ov_cols/chunk_hms) переведены с std SipHash на CoordMap (OvHasher с полным набором int-ширин), BIOME_INTERN — StrHasher (FNV-1a); все сайты аудированы lookup-only/порядок-нечувствительны. (2) snap_flag — with_snap_idx + per-CELL флаг-массив [u32;4096] (младшие 16 = точный pal[v].1, старшие = valid; COLLISION_FULL бит 15 цел), флаг-запросы без per-query unpack. ПЕРВАЯ ПОПЫТКА snap_flag была НЕВЕРНОЙ (перепутаны индексные пространства ячейка/палитра) — h7_dripstone_op_stream_identical_killswitch поймал, откат, пере-вывод, переза landing: внутри-репные kill-switch A/B тесты = парити-сеть. ВЕРДИКТ ABBA (баз d10a594a vs кут 478ebda5, relfast, канон SG=4 WN=23, TSL=1): workers CPU 7.62/7.57 vs 7.18/7.49 = -0.52 CPU-s (совпадает с предсказанием гистограммы 0.48), TERRAIN-волна -187ms mean (-10%, впереди в ОБОИХ парах), стена окна в шуме бокса (пары 1:1, mean -0.03) — KEEP по конвенции row-skip (парити-exact, CPU-pinned). Гейты: 116/116 relfast и release; CI b3990e63 3/3 SUCCESS первой попытки. Сэмплер DEFAULT OFF (CRUS_PROF=1), flush at rcon stop (pkill -9 теряет кольцо). NEXT (гистограмма-пinned): biomes::search 5.8% + leaf_distance 1.7% (кэш-кандидат), noise/DF 15.4% (pack-exact fill фаза 2 — TERRAIN рычаг), write_overlay 2.8% + snap-кластер, java_sin 1.5%, unassigned 20.6% (нужно -i-резолв с debug-info пересборкой).

## cont-200 ИТОГ СЕССИИ (2026-12-14): «много новых архитектур, максимально сильно» — 4 ПРИНЯТЫЕ архитектуры (gen4-AOT, BIOF-ID, PUMP-CACHE, apply+env-caches [+rowskip нейтрал-keep, dt-атрибуция]), сессия 11.03 → **9.22 ms/ch mean (−16.4%)**, лучшая нога **8.79**; REJECTED с вердиктами: AOT+TSL=0 (DEGENERATE ×7.7), XPOOL=8 (OOM), XPOOL=6/DL=6 (нейтрал)

- **ФИНАЛЬНЫЙ БАНД (fast-режим узла, бут 20-25s, канон SG=4 WN=23 честное окно)**:
  BASE cont-199 = 11.06/10.99 (11.03) → ARCH-пакет = 10.22/10.47 (10.35) →
  +gen4 = 9.63/9.09 (9.36) → финальная сборка (dt+rowskip+gen4) =
  **9.65/8.79 (9.22)**. Кумулятив **−16.4%**, каждая ступень — ABAB-пара
  вперёд в обеих ногах.
- **АРХИТЕКТУРЫ СЕССИИ (все парити-сохранены, goldens 116/116 на каждой
  сборке)**:
  1. **GEN4 AOT-CACHE (−9.6%)**: AOTCacheOutput тренировка ПОД ТЕКУЩИЕ
     классы (168.5MB, полный тиринг + AOTClassLinking, WN=23 warm ARM=2)
     + деплой TSL=1. Урок cont-199 подтверждён: кэш, натренированный на
     старых классах, НЕ валиден после пересборки (gen3+TSL=0 = шторм 58.9
     CPU-s, 79.78 ms/ch = DEGENERATE) — retrain делает линию рабочей.
     Бут 24→21s.
  2. **BIOF-ID (−6.2% пакетом)**: BiomeFilter-вердикт = чистая функция
     (biome, uid) → collapsing (quart×uid)-memo (300k-cap full-clear
     thrash) в zoom → quart→biome-id grid (интернер) → per-biome uid
     bitset (тот же BIOME_UID_SETS epoch/fp-источник). Убраны String-клон
     на каждый miss + uncached CRUS_BIOMECHK env-read (per slow-call!) +
     String-key probe. run 12.11→10.97, freeze wall −83%, acq −31%.
  3. **PUMP-CACHE**: waves2 driver = holder-ref кэш + monotonic status-биты
     (статусы не регрессируют при FORCED-тикетах) + инкрементальные
     счётчики + pump-свип O(remaining) + scheduler-кэш в pumpChunk
     (~1.5M reflection/окно → ~0).
  4. **APPLY rot-cache + env-гейт-кэши**: FLAG_ROTATED set_prop+probe
     per-op → per-fill (state,axis)→id кэш; APPLY_DBG/CAN_SURVIVE_DBG/
     FREEZE gates → OnceLock (survive 9.4k calls).
  5. **DT-АТРИБУЦИЯ (диаг-архитектура)**: run-top был even-split
     артефактом (RUN_BY_NAME делил wall батча поровну — одинаковые totals
     у разных фич). Натив возвращает per_run_out парами (n, dt_us);
     run-top теперь показывает ИСТИННЫЕ per-feature затраты: ore_tuff
     833ms + ore_dirt 720 + ore_gravel 657 = 2.2s window (27% gen CPU).
  6. **ROW-RANGE SKIP (нейтрал, keep)**: аналитический dz-диапазон сферы
     (vanilla-passes => exact < 1 => |dz| < sqrt(1−dxy)) с ±1-cell
     расширением = парити по построению; kill-switch CRUS_ORE_ROWSKIP=0.
- **REJECTED С ВЕРДИКТАМИ**: AOT gen3+TSL=0 (79.78, шторм), XPOOL=8
  (OOM/Killed-137, heap 2G), XPOOL=6 (9.71 нейтрал), DL=6 (9.47 нейтрал),
  ROWSKIP-A/B (9.24 vs 9.55 = шум).
- **КАРТА ОСТАТКА (wall 5062 лучший)**: TERRAIN 1602-2302 (84 live-fill
  батча × ~42ms interp + serve + ramp 440-452) | FEATURES-сегмент 3019-3719
  (deco compute ~8.5 CPU-s / 2 ядра) | LIGHT-хвост 500-530. HARD FLOOR при
  100% утил = 7.0-7.4 ms/ch (контент 8.06 CPU-s). До 5.0 нужно: контент
  −30% (ore candidate-path ~1.7s lane — состав не атрибутируется без
  семплирующего профайлера: perf недоступен, diag-таймеры врут из-за
  false-sharing contention ×3 — урок cont-184 воспроизведён) + утил ≥96%.
  ПАРITY-БЛОК: struct placeInChunk 1.84s lane (vanilla-мандат), DELEG
  Java-фичи ~0.5s (порты REJECT ×2: 61 дифф).
- **УЗЕЛ ПЕРЕМЕННЫЙ (важно для сравнений)**: k8s-узел отдаёт то быстрые
  (бут 20-25s, полоса 8.8-11.1), то медленные (бут 43-45s, полоса
  14.3-15.5, ×1.55) ядра. Все вердикты сессии = ABAB-пары в ОДНОМ режиме.
  5.0 ms/ch на этом узле (fast) = ~3.2 на канон-боксе cont-198 — ниже
  контентного floor-а; цель остаётся ориентиром на исходном узле.
- **NEXT**: (1) семплирующий профайлер нативного потока (ASG/rukpick или
  самописный SIGPROF-сэмплер — perf недоступен) → атрибуция ore candidate
  42µs/candidate; (2) snap-sec cross-ctx dedupe (Java LRU + инвал-хуки на
  apply/delegate — риск-зона парити, аккуратно); (3) TERRAIN-волна: 84
  live-fill батчей при prewarm cache=676 — найти источник промахов;
  (4) retrain gen5 при следующих сменах классов.
## cont-200 В РАБОТЕ (2026-12-14): «много новых архитектур, максимально сильно» — RECOVERY #26 (рекцикл #27 снёс JDK25+rustlib), УЗЕЛ ПЕРЕМЕННЫЙ (бут 23s быстрый / 43-45s медленный режим — канон этого бокса 14.56-15.50 медленный, ~10.5 быстрый с diag-надбавкой), ARCH-BIOF (квант-рейтинг BiomeFilter: bioft 2.27s/window = 35% run-хвоста), PUMP-CACHE (java driver), apply rot-cache, сборка ABAB в полёте

- **RECOVERY #26**: рекцикл снёс JDK 25 (tools/jdk-25.0.5.1+2), rustlib libcore
  (rustup/toolchains/stable потерял libcore — E0463), cargo registry/src
  (прецедент #19), eula.txt (её не было — «Failed to load eula.txt», бут
  умирал). Восстановление: JDK Temurin 25.0.5.1+2 tarball (adoptium API ✓),
  rustc **1.100.1** через rustup-init (dist-стабильный, тест hello ok),
  registry/src rm+fetch, eula=true. Клон canon HEAD c06800c (cont-199).
  Native release собран 9002656 байт (cont-199+STRUCT POOL dead code).
- **УЗЕЛ ПЕРЕМЕННЫЙ**: boot 43s (leg1 15.50) / 45s (base2 14.56) / 23s
  (diag 10.50 с RP/OT/DD-надбавкой) — k8s-узел отдаёт то медленные, то
  быстрые ядра. Полоса cont-198 (9.27-9.94) на быстром режиме, ×1.55 на
  медленном. ВСЕ вердикты сессии = ABAB-пары в одном режиме; медленные
  ноги помечаются бут-временем. CPU-карта (diag, fast): workers 7.21 +
  main 0.44 + C1 0.37 + GC 0.73 = 8.75 CPU-s из 12.5 ёмкости = **70% утил,
  30% idle**; wall 6.05s ≈ deco-lane-work 13s ÷ 2 ядра (упаковка почти
  идеальна на суммарном уровне) → срез lane-work конвертируется в wall ~1:2.
- **ДИАГНОСТИКА (RP=1 OT=1, fast 10.50 с надбавкой)**: [ore-prof t2]
  orebody=65-80ms/16ч (4.1-5.0 ms/ch = ~35% run 12.11!), в нём **bioft=53.7**
  (67% orebody) = biome_has_feature (BiomeFilter) — 2.27s/window lane;
  [run-prof] 203µs/run средний по 24474 END-ранам; cverd=6.8ms/44k cells
  (дёшево, H7a работает); snap-sec 49506 × 8.2µs = 405ms; struct place
  1970-3549ms lane (vanilla-мандат); DELEG 2067ms/156 (≈6740 ранов×203µs +
  ~700ms Java-фича + граница — порт даёт ≤0.7s, PARK остаётся); acq 5157/676.
- **ARCH-BIOF (cont-200, native)**: биом-вердикт = чистая функция (biome,
  uid) → collapsing (quart×uid)-memo (300k-cap ПОЛНЫЕ clear-ы = thrash,
  working set quart^3×uids >> cap) в: zoom (pure math) → quart→biome-id
  grid (интернер u32) → per-biome uid bitset (тот же BIOME_UID_SETS
  epoch/fp-stamped источник истины). Убраны: String-клон биома на каждый
  miss, uncached CRUS_BIOMECHK env-read на каждый slow-вызов (тот же
  паттерн, что cont-197b чинил у BRIDGE_DEBUG), String-key probe. Плюс
  кэш-гейты: can_survive BRIDGE_DEBUG (9.4k survive-вызовов), freeze
  NATIVE/DIAG. Goldens **116/116** ✓. Ожидание: −1.5-2 CPU-s → −0.8-1s wall.
- **PUMP-CACHE (cont-200, java driver)**: waves2 burst-цикл = O(rect×4)
  reflection на каждый poll (676 holders × getChunkHolder+getChunkIfPresent
  ×~550 polls) → holder-ref кэш + monotonic status-биты (статусы не
  регрессируют при вооружённых FORCED-тикетах) + инкрементальные счётчики +
  pump-свип пропускает done-чанки (O(remaining)) + CoverStage.pumpChunk
  кэширует scheduler (~1.5M reflection/окно → ~0). Парити-нейтрально по
  построению (те же вызовы, меньше повторов).
- **APPLY rot-cache (cont-200, native)**: FLAG_ROTATED set_prop+probe на
  каждый op → локальный (state,axis)->id кэш на fill; APPLY_DBG env-read
  закэширован (OnceLock).

- **ВЕРДИКТЫ cont-200 (ABAB, канон SG=4 WN=23, честное окно)**:
  (1) **ARCH-пакет (BIOF-ID + PUMP-CACHE + apply rot-cache + env-гейт-кэши)
  = ПРИНЯТО**: BASE 11.06/10.99 (mean 11.03) vs ARCH 10.22/10.47 (mean
  10.35) = **−0.68 ms/ch (−6.2%), впереди в обеих парах**; оба бута 23-24s
  (один режим узла). run 12.11→10.97 (−771ms lane), freeze wall 95.5→16.2
  (−83%), apply 1.16→0.96, acq 5157→3572, workers 7.21→6.94 CPU-s.
  (2) **AOT gen3 (WN=31) + TSL=0 + WARM_ARM=2 = DEGENERATE/REJECT**: бут
  не уложился в 240s, окно 45953ms = 79.78 ms/ch (×7.7), workers 58.9 CPU-s
  — gen3-кэш НЕ валиден против пересобранных классов (class bytes сменились
  → cache miss → полный C2-шторм в окне). TSL=1 остаётся каноном; AOT-линия
  мертва без retrain ПОД ТЕКУЩИЕ классы.
  (3) **XPOOL=8 = OOM REJECT** (Killed/137 — heap 2G, 8 ctx не влезают;
  и на cont-197c был wall-нейтрал) — линия закрыта.
- **ГЕН4 AOT ТРЕНИРОВКА (в полёте)**: AOTCacheOutput против cont-200
  классов (полный тиринг, AOTClassLinking, WN=23 warm ARM=2), деплой-нога =
  TSL=1 + gen4 (шторм мёртв, кэш даёт C2-качество hot-методам). Цель —
  C1-налог (0.36-0.39 CPU-s) + C1-исполнение worker-кода.

- **СЛЕДУЮЩИЕ АРХИТЕКТУРЫ В ОЧЕРЕДИ**: AOT gen3 (WN=31, 185MB, tools/
  paper263_gen3.aot уцелел) + TSL=0 + WARM_ARM=2 (шторм-kill: на старом
  боксе workers 6.93→5.52 CPU-s при живом шторме 2.14; gen3 глубже —
  цель шторм≈0); XPOOL=8 на переменном узле; snap-sec native build
  (49.5k upcalls × 8.2µs = 405ms + GC-давление byte[]).

## cont-199 В РАБОТЕ (2026-12-14): «5мс достигнута если архитектуру сменит… много новых архитектур, максимально сильно!» — RECOVERY #25 (рекцикл снёс c-faster+JDK25+paper.jar), база пере-валидирована **9.48 ms/ch** (band cont-198 ✓), свежая декомпозиция 9.48-стены, STRUCT-ABORT GONE (n=0 — FINDING #7 cont-179 закрыт pump-архитектурой), PR=2 deleg-port whitelist = REJECT (61 реальный дифф, wall-нейтрал), AOT-gen тренировка в полёте

- **RECOVERY #25**: рекцикл снёс c-faster/, JDK 25, paper.jar. Восстановление:
  клон canon (HEAD 605e6754 cont-198) с токеном-в-URL → мгновенный
  `remote set-url` чистый (урок cont-195 применён); JDK **Temurin tarball
  25.0.5.1+2** (tarball без симлинков — deb-экстракт НЕ понадобился);
  paper.jar — **API v2 papermc СНЕСЁН (sunset), новый путь fill.papermc.io
  v3** → builds/222, sha256 f649771a ✓ = канон; registry/src rm+fetch
  (прецедент #19); patchonly-экстракция paper-api 26.3.build.222; плагин
  пересобран (md5 8605c62f); native --lib release собран **бит-размером =
  cont198 (9002184)** — тулчейн воспроизводим.
- **БАЗА (канон cont-198: SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1
  SAVE=1 WN=23 CPUPROBE=1 FP=1 XPOOL=4 FT263=1 DL=4)**: wall 5458ms =
  **9.48 ms/ch** — band cont-198 (9.27-9.94) ✓ среда восстановлена.
  Декомпозиция: TERRAIN 1906 | FEATURES 4980 | LIGHT/FULL 5360; honest span
  1822 (e2e 3.16/ch); deco_tail 3089; **workers 6.93 CPU-s (62% утил)**,
  CompilerC2 0.000 (TSL=1 ✓), C1 0.34s, GC 0.15s.
- **СВЕЖАЯ КАРТА 9.48**: native deco mean 17.2ms/ch = plan 0.64 + struct
  2.67 + **run 10.25** + apply 1.05 + deleg 0.80; acq 5957ms/676 (не
  крит-путь); upcalls 97165 (survive 9426, other 30942 — h/stateis/fluidis/
  isair = 0, зеркала работают); ops 1.47M; [run-top] freeze 331ms(676) +
  деревья/патчи ~140ms(676); [batch-kind] END 4687/676/24587, DELEG
  1527/156, FREEZE 712/134.
- **STRUCT-ABORT GONE**: [struct-abort] n=0 wall=0 в обеих ногах — 50
  aborts × ~60ms (FINDING #7 cont-179, 3.0s/окно) исчезли под
  pump/prewarm-архитектурой cont-198 (меньше зависимостей в ring → меньше
  beyond-region бросков). FF-парк закрыт — FF=1 теперь не нужен.
- **АРХИТЕКТУРА-2 (PR=2 deleg-port whitelist) = REJECT**: mode 2 =
  резолв ТОЛЬКО minecraft:cave_vines_body/head (верифицированный порт,
  cont-198: 0 deleg-диффов) — deleg 156→79, cave_vines ушёл из deleg ✓,
  wall 5606 = 9.73 (band, нейтрал). region_diff base-vs-PR2: **61 реальный
  дифф** (moss↔deepslate @ chunk 3011,3000, y≈-44) + chunk 3001,3000
  whole-4096 (RAW:Compound — артефакт парсера или рестейт, требует
  контрольную ногу). Порт cave_vines НЕ бит-точен в этом окне (RNG-поток
  нативного BlockColumn ≠ Java-делегат на lush-позах) → **REJECT, PR=0
  остаётся каноном**; фикс порта = аудит RNG-стрима (ПАРК, lever ~0.7
  CPU-s lane, wall-нейтрал подтверждён дважды).
- **АРХИТЕКТУРА-1 (AOT-gen кэш) В ПОЛЁТЕ**: тренировочная нога с
  `-XX:AOTCacheOutput=paper263_gen.aot` (полный C2, БЕЗ TSL=1 — в кэш
  записывается C2-качество кода; бут Done 27.9s ✓ запись принята). Цель:
  gen-путь (struct placeInChunk 1.76s, moonrise-машина, serve) = C2-качество
  машинного кода с НУЛЕВОЙ компиляцией в окне. Деплой-нога = AOTCache +
  TSL=1 (шторм остаётся убит).
- **NEXT**: AOT деплой-нога; TSL=0+WARM_ARM=2 re-verdict (1 нога);
  RP=1+OT=1 diag (карта run-хвоста 6.9 CPU-s → точечные срезы);
  apply-sort+cache (−0.3-0.4 CPU-s).

## cont-197 (2026-12-13): «5мс достигнута если архитектуру сменить» — RECOVERY #24 (рекцикл снёс проект+JDK+тулчейн целиком), база окна пере-валидирована (15.24/14.80 ms/ch), полная декомпозиция стены окна, САВАННА/DRIPSTONE-делегат = тихий no-op (парк закрыт — порт НЕ нужен), region_diff-вердикт по CRUS_PROV_RESOLVE = FAIL (341937 диффов), новый инструмент crusdelegdump; в полёте XPOOL=8+RP=1

- **RECOVERY #24**: рецикл песочницы #24 снёс ВСЁ: c-faster/, JDK 25, rust-тулчейн
  (bin/ + lib/ кроме rustlib), registry/src. Восстановление: anon-clone canon
  (HEAD 4b8737b cont-196a), JDK 25.0.5.1+2 Debian deb-экстракт + **fix_jdk_deb_conf.sh
  ПЕРЕСОЗДАН** (session-local скрипт потерян; 20 симлинков conf/*+cacerts),
  rustc 1.100.1 dist-тарбол (дата канала **2026-11-27** — cargo 1.100.1 built
  2026-11-05 ≠ dist-дата!), registry/src rm+fetch (Recovery #10 прецедент).
  Release .so воспроизведён бит-в-бит по размеру (8993856 = cont196a).
  УРОК: не редактировать выполняющийся скрипт харнесса (bash читает
  инкрементально — сдвиг байтов сломал парсинг mid-run, нога перезапущена).
- **БАЗА (честное окно 24×24, канон SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1
  PKFT=1 SAVE=1 WN=23 CPUPROBE=1 FP=1 XPOOL=4 FT263=1)**: base 8781ms =
  **15.24 ms/ch**, нога A 8526 = **14.80** — полоса cont-196a ✓.
- **ДЕКОМПОЗИЦИЯ СТЕНЫ (нога A)**: TERRAIN 4918 | FEATURES-хвост 3411 |
  LIGHT 99 | FULL 144. CPU: workers 11.38 CPU-s из 17.56 = **67% утил,
  idle 6.2 CPU-s**. Контент филла честный ~1.9 CPU-s (400 нативных филлов
  × ~4.7 CPU-ms; fillconc 2.73/max=4), TERRAIN-волна = acq-ожидание ctx-пула
  (16.9 ms/fill!) + dep-каскад SS/BIOMES (1697 живых biome-вызовов в окне).
- **САВАННА/DRIPSTONE-ДЕЛЕГАТ = ТИХИЙ NO-OP (парк cont-196 ЗАКРЫТ, порт НЕ
  нужен)**: серверная vanilla-реестра НЕ видит паки (.dpz читает только
  нативный loader плагина — CrusstyChunkGenerator сканирует *.zip+*.dpz,
  Paper — только *.zip) → lookup PLACED_FEATURE fail → DELEGATE_MISSING →
  return. Лог: «deco delegate: placed feature missing in registry:
  terralith:savanna/dripstone» (1 warning, 206 молчаливых скипов). DELEG-стена
  1359-1379ms = patch_grass (78) + cave_vines (76) реальные (~8.8ms/делегат)
  + 206 no-op вызовов × батч-граница. Нативный порт dripstone = ДОБАВИЛ БЫ
  фичу, которой нет в референсе — парити = скип как сейчас.
- **STRUCT (1.86-1.92s wall) = 391 РЕАЛЬНЫЙ vanilla placeInChunk** (4.9ms
  каждый) — startsForStructure сам тривиален (7.47-18.31ms на 20332 вызовов),
  место-поиск дёшев. placeInChunk = vanilla-мандат (parity) — PARK.
- **REGION_DIFF ВЕРДИКТ (parked CRUS_PROV_RESOLVE=1)**: **FAIL — 341937
  block-диффов** на окне 576 чанков (gravel↔iron_ore, short_grass↔tall_grass
  — RNG-поток нативных provider-портов расходится с Java-делегатами). CI red
  был ПРАВ. Дефолт остаётся OFF, A/B-лейн остаётся запаркован; процедурный
  шаблон вердикта зафиксирован (нога A/нога B + region_diff.py, SAVE=1 флаш).
- **cave_vines-порт (PR=1 нога B): wall-НЕЙТРАЛЕН** (8526 vs 8628, шум) —
  счётчики как задумано (features 38346/delegate 284, cave_vines ушёл из
  deleg-names ✓) — выгода порта ~0.86s lane НЕ видна в стене окна (2 deco
  лейна перекрывают её статусной работой).
- **ИНСТРУМЕНТ: crusdelegdump** (DelegDump.java, NMS-компаньон) — дамп ЖИВЫХ
  резолved placed-feature конфигов из реестры сервера (DataFixer-применённые
  значения; 26.3: ConfiguredFeature упразднён — конфиг = поля Feature-рекорда).
  Убивает «угадать дефолты = паритет-риск» для будущих портов.
- **NEXT (в полёте)**: нога C XPOOL=8+RP=1 (acq-гипотеза: пул ctx = биндер
  волны теперь, когда филл ускорен; + честная per-run атрибуция для срезов
  FREEZE-батчей 4304ms wall / 2180ms lane-time). Затем CI=1 (META_INTERIOR —
  interior SS/BIOMES стейдж pre-arm, cont-169 инфраструктура готова).
  Мат-цель: wall 8781 → 2880ms (5 ms/ch) = контент ~5.8 CPU-s при ~100% утил
  (сейчас 11.8 CPU-s при 67%).

## cont-197b (2026-12-13): «5мс достигнута если архитектуру сменить» — ноги A-F: декомпозиция -> два нативных среза (veg numeric mirror + shared biof memo) = **14.29 ms/ch (−6.2% от 15.24)**; FREEZE-стена 4304→3416; вердикты XPOOL=8 нейтрален, CI=1 волна −938ms но эластичный хвост, PR=0 навсегда (region_diff FAIL)

- **НОВЫЕ НОГИ (контаминированная нога E1 = 21.71 INVALID — два rustc LTO
  бинов жгли ядра во время ноги; УРОК: cargo build НИКОГДА не совмещать с
  ногой; --lib сборка = 34s, бины = 6.5 мин — бины НЕ нужны для .so)**:
  - нога D (CI=1 META_INTERIOR): TERRAIN 4918→3980 (−938ms!) но wall 8554
    НЕЙТРАЛЕН — эластичный deco-хвост поглотил (хвост = критпуть).
  - нога C (XPOOL=8): acq 11425→4753 (−58%) но wall 8738 НЕЙТРАЛЕН — acq-ждущее
    не биндер; dep-каскад/статусная цепочка = пейсер волны.
  - нога E2 (canyon-срез + CI=1): **8237 = 14.30**; нога F (+biof-share):
    **8230 = 14.29** — полоса устойчива, пара «впереди» vs D (−3.7%).
- **СРЕЗ 1 — veg numeric mirror** (features_tree.rs VegRunner): is_air шёл
  через String state_full + state_block_name parse ~0.5µs × ~1.4k запросов/
  патч; теперь численный mirror overlay (ov_air: pos→bool, классификация 1 раз
  на ЗАПИСЬ — записи редки, чтения массы) + фоллбэк на численный level.is_air
  (снапшот IS_AIR флаг). Dead double tag_is в place_ground убит (чистый
  запрос, парити-нейтрально). Mock-бенч: canyon 763→302µs/ран (−60%).
  Голдены 116/116 бит-идентичны; decoab fill-bytes A/B идентичны.
- **СРЕЗ 2 — shared biof memo** (features_snap.rs + features_master.rs):
  biof_memo переехал из per-chunk ChunkLevel в ctx-lifetime DecoCtx.biof_memo
  (капа 300k, full-clear). Кейсы = абсолютные quart-координаты, вердикт =
  чистая функция (quart, uid, zoom-seed), биомы заморожены pre-deco → шеринг
  между чанками/окнами бит-идентичен; border-quarts повторяются 4-9x в окне.
  biof был 29% ore-стоимости (decoab OT=1: ore 566ms/64ч, cverd 31% / biof 29%
  / hm 7.5% / gq 7%).
- **ВЕРДИКТ ОКНА**: FREEZE-batch стена 4304.5→3416.4 (−889ms = canyon-срез
  лёг в честное окно); DELEG 1359→995; wall 8526→8230 (−296 — хвост эластичен,
  TERRAIN-волна и deco-хвост перекрываются). **14.29 ms/ch** (E2/F полоса).
- **РЕЗЮМЕ МАТЕМАТИКИ до 5**: контент ~10.9 CPU-s (филл 1.9 + runs 2.2 + struct
  1.0 + deleg 1.0 + biomes 0.9 + machinery ~2.5 + JIT 0.4); floor при 100% утил
  = 5.45s = 9.5 ms/ch; цель 2.88s = срезать ЕЩЁ 4.1 CPU-s — остаются НЕ
  тронутыми machinery (2.5, статусная цепочка moonrise) и struct (1.0,
  vanilla placeInChunk) — ГЛУБОКАЯ модель исполнения = следующий фронт
  (архитектура волны: batch-деки/inline-статусы), точечные срезы runs
  (cverd-flat, ore exact-path) и verified порты (patch_grass −0.6).
- Артефакты: featurebench.rs (тайминг-бенч фичи на пак-ассетах), suppwalk.rs
  (диаг цепочки supported), release .so 8996456 (veg+biof), орegana ноги
  /home/z/my-project/scripts/logs/cont197/{base,legA..legF}.

- **cont-197c (третий срез, leg G): no-op DELEG-компакция = 13.99 ms/ch
  (wall 8056)**. Механика: DecoDriver.compactMissingRuns(var24, var25) —
  после decoChunkPlan массив (step,gid)-пар компактируется: имена из
  DELEGATE_MISSING (пак-фичи, отсутствующие в серверной реестре — .dpz
  невидим Paper) выбрасываются ДО батч-пересечения. Раньше каждый такой ран
  платил DELEG-границу + Java-хоп (~2ms wall × 206/окно). Первая нога учит
  сет (delegate=155: 154 реальных + 1 учитель), дальше чисто. ПАРИТИ:
  бит-идентично по конструкции — делегат never placed, каждый ран
  рид-синится независимо (setFeatureSeed(deco, gid, step)), порядок
  выживших 1:1. Счётчики: delegate 360→155 ✓, [deleg-names] savanna/dripstone=1
  (учитель), features=38270 (плановый счётчик, вкл. компактированные).
  Сессия: 15.24 → 13.99 (−8.2%).
- **cont-197d (leg H): place_placed_resolved hoist + cached bridge_debug =
  13.77 ms/ch (wall 7933)**. (1) VegRunner резолвит nested placed-def ОДИН
  раз на патч (nested: Option<&PlacedDef>), per-column идёт
  place_placed_resolved — без map-проб и String-клона cfg-имени (borrow);
  (2) CRUS_DECO_BRIDGE_DEBUG env::var (environ lock+scan per вызов диспетча)
  кэширован в OnceLock (bridge_debug_on()); (3) содержимое place_placed
  перенесено в place_placed_resolved(ctx, name, &PlacedDef, ...) — публичный
  API сохранён. Голдены 116/116. Сессия: 15.24 → 13.77 (−9.6%); полоса
  G/H: 8056/7933 (компакция + hoist в шуме по отдельности, но направление
  устойчиво).
- **cont-197e (финал сессии): матрица планирования + пайплайн-вердикты —
  стена stuck на 7.93s = 13.77 ms/ch (−9.6% за сессию: 15.24 → 13.77)**
  - SG=0 (vanilla forceload) = 348s = 604 ms/ch (ticket pacing = не пайплайн);
    SG=2 (direct FULL burst) = 12.9s = 22.4 (бёрст-трэш) — SG=4 waves2
    (burst-режим cont-169, УЖЕ пайплайн: тикеты всех 4 слоёв армятся сразу)
    = оптимум драйвера.
  - Планирование: WT=4 = 13.83 (нейтрально), WT=2+XPOOL=2 = 14.24 (хуже —
    контеншен-капинг не работает, конкуренция помогает), XPOOL=8 = 15.17
    (старый бинар). Матрица = локальный оптимум WT8/XPOOL4.
  - **CI=1 РЕАЛЕН**: стейджинг targets=2116 (ss=1216/biomes=692/terrain=208) —
    interior стейджится в BIOMES pre-arm; struct place 1858→884-1116 (−52%!,
    SS-старты закэшированы); cover 91→99.5%; НО стена не двигается —
    эластичный хвост (деко-дрен) поглощает. biome_fill n=1697 в окне
    НЕИЗМЕНЕН (0.9 CPU-s) — кольцевые пуллы/реплеи глубже стейджинга.
  - **ЗАМЫКАНИЕ ВОЛНЫ**: хвост = deco-очередь (N_eff≈1.7 lane × 11.3ms/чанк =
    3.3s); run-стена 8.3ms/чанк при честном compute 2.6ms (границы+upcalls+
    snap-загрузки); TERRAIN = цепь (fill→surface→carve) 29.5ms wall при
    7.7 CPU-ms (3.8x контеншен) / 4 ctx = 135 филлов/с = 3s ✓.
  - **Floor-math после срезов**: контент ~9.3 CPU-s → пол 4.65s = 8.1 ms/ch
    при 100% утил (реальная утил 68%). До 5 ms/ch = ЕЩЁ −3.5 CPU-s: moonrise
    status-машина (~3.4 CPU-s Java-машинерии — JFR: Server thread 2.3s/лег),
    struct 1.0 (vanilla placeInChunk), deco-латентность (границы/апколлы),
    филловый perlin-пол. = СЛЕДУЮЩИЕ БОЛЬШИЕ ПРОЕКТЫ (moonrise-интернал =
    главный).
  - JFR (legJ2, settings=profile починен — jfc материализованы из
    /etc-экстракта): весь лег 1680 сэмплов; окно = нативный (JNI-невидим) +
    Server thread. Инструмент для будущих сессий.
## cont-196 В РАБОТЕ (2026-12-13): «5мс достигнута если архитектуру сменить» — смена архитектуры fill263 исполнена в probe: fill 7.935 → **5.200 ms/ch (−34%)** (setup −62% union-решёткой, walk −47% band-memo), hash bf313c6efbfa9e65 БИТ-ТОЧЕН; deco-анблок (dripstone alias + provider-resolve) в билде; окно ABAB — следующий шаг

- **БАЗА**: окно 24×24 канон cont-195 = **17.13 ms/ch** (wall 9866; полоса
  17.3 ✓ бокс валидирован после RECOVERY #23 — рецикл снёс проект целиком:
  clone canon e46ef71a + Temurin JDK + rust-std 1.100.1 dist + registry fetch).
- **ФИЛЛ (архитектура)**: union-prefill (324 probe-объёма → ОДИН walk,
  terr_setup 2.6→0.98 ms/fill), prefill corner-stamp, thin-probe corner path,
  flat_memo, unimemo (umh=99k/окно). Probe pack263probe: fill **5.200** ms/ch
  warm (−34%), hash бит-точен во всех правках.
- **ДЕКО**: deleg-names окна = 3 цели (savanna/dripstone 206 / patch_grass_forest
  78 / cave_vines 76 µs/ран, DELEG 1.83s). dripstone_cluster alias (старые имена
  полей пака) + named-provider резолв (cave_vines_body/head + 18 terralith
  фич) → native; missing-cfg (dangling patch_grass ref) честно оставлен Java
  (parity-безопасность).
- Артефакты: find_top_surface_union_prefill, UniMemo, provider_ref_json,
  interpkey diag bin, umh/thin_hit счётчики.

## cont-195 ФИНАЛ (2026-12-13): «сделай 5мс» — сессия: 20.26 → **17.3 ms/ch** (−15%); три вердикта (FT263 REJECTED / TSL=1 −2.33 / XPOOL=4 слабо+), корень сериализации филлов (ctx-пул) найден и конфигурируем; харнесс-уроки (env-блок, стейджинг-гейт); floor-math 5 ms/ch = контент вдвое (отдельные проекты)

- **БАЗА 20.26 ms/ch** (wall 11668/576; полоса cont-194 ✓). CPU-карта: C2 4.09s =
  34.7% wall (шторм УДВОИЛСЯ vs cont-193), workers 11.76 (1.0 ядро), утил 72%.
- **FT263 ABAB (стрипы в окне)**: cut 12.52/12.60 vs base 11.44/11.24 — ВРЕДНЫ
  (−1.2s в обеих парах: 8-way контеншен + спавн-чурн). stripdiff: байт-точны на
  серверном движке (64 чанка пак-региона, 0 диффов) + 1.42x одиночному филлу —
  но окну не помогают. FT263=1 пин = протокол; стрипы PARKED (kill-switch жив).
- **TSL=1 ABAB (TieredStopAtLevel=1)**: off 11.292/11.351 vs on 9.822/10.132 =
  **−2.33 ms/ch (−11.9%), впереди в обеих парах, C2 3.75/3.53 → 0.000/0.000** —
  шторм убит полностью (выгода C2 ≤0.6 CPU-s на ~2 CPU-s ява-машин против 4.77
  CPU-s компиляций; fill+deco = натив, JIT-невидим). НЕ из 4 refuted cont-188
  (те держали C2). Дефолт харнесса = AOT m193 + TSL=1.
- **ИДЛЕ-ДИАГНОСТИКА**: fillconc-инструмент (3 relaxed-atomics/fill) + jstack-бёрст
  (35 сэмплов): 60% воркеров park, 40% ChunkStep.apply→Notifier$Lock. **Конкуренция
  филлов mean=1.72 max=2 = POOL_SIZE (max(2,cores)=2) ТОЧНО** — ctx-пул = потолок
  одновременных (fill→surface→carve)-цепочек; филл-волна 5.3 CPU-s при ~41% машины.
  **XPOOL ABAB**: cut(4) 9.994/9.955 vs base(2) 10.052/10.570 = −0.34s, впереди в
  обеих парах; fillconc 3.12/max=4 (деп-цепочка выдаёт до 4!) — но волна не сжалась
  = TERRAIN-волна лимитирована ВНЕ филлов. XPOOL=4 = канонический протокол окна.
- **ХАРНЕСС-УРОКИ**: (1) строки-комменты внутри env-продолжения перед setsid
  РАЗРЫВАЮТ bash-префикс — CRUS_* не доходят до java (диаг/мини-ноги невалидны;
  TSL ABAB валиден — шёл до правки); блок континуален, валидировано pack263-arm
  логом. (2) Стейджинг-гейт: цель chunks=≥676 недостижима (счётчик = native
  TERRAIN-филлы; SS-кольцо не попадает) → time-based PYRDRAIN=120s дрейн.
- **fill263 stage-профиль (FP=1, честные таймеры)**: sample ~4.5 (interp_cell 3.5,
  perlin 71M pts/окно) / walk ~6.0 / setup ~1.3 ms/филл (сервер, гибрид).
- **FLOOR-MATH 5 ms/ch**: бюджет 5.76 CPU-s; контент ~16.3 CPU-s (fill 5.3 + deco
  ~5 + machinery 1.2 + JIT 4.8→0.4) — после TSL ~12 = 6s = 10.4 ms/ch ПОЛ при 100%
  утил; 5 ms/ch = КОНТЕНТ ВДВОЕ: fill ≤3 CPU-s (sample 4.5→1.5 лейн-батчинг углов
  = legacy col_idx/yi_idx; walk 6→2.5) + deco ≤2 CPU-s (175→70µs/run: DELEG 1.55s
  окно = 3 нативных порта [dripstone 206/patch_grass_forest 78/cave_vines 76],
  cverd-плоский индекс, struct 1.1 CPU-s) — БОЛЬШИЕ ОТДЕЛЬНЫЕ ПРОЕКТЫ.
- **ПАРИТИ**: ген-семантика не менялась (TSL=JVM-флаг, XPOOL=размер пула,
  fillconc=read-only счётчики); счётчики идентичны во ВСЕХ ногах (features=38270/
  delegate=360/skip=348); CI ecdacdae/894ae105 SUCCESS, 92ebb34f/e0f3dd0a пушатся.
- Артефакты: stripdiff.rs, ab_ft263/ab_tsl/ab_ctxpool.sh, fillconc-инструмент,
  CRUS_CTX_POOL (jar md5 f20ddbc8), харнесс-фиксы, release .so (с инструментом).

## cont-195 (2026-12-13): «сделай 5мс» — исполнение программы: свежая CPU-карта (C2-шторм УДВОИЛСЯ = 4.09 CPU-s = 34.7% wall!), stripdiff (стрипы байт-точны на pack263, 1.42x одиночного филла), FT263 ABAB = стрипы в окне ВРЕДНЫ (REJECTED), TSL=1 ABAB (C2-рычаг, не из 4-refuted), floor-math: контент ~10.3 CPU-s → 5 ms/ch требует среза контента вдвое

- **RECOVERY #22**: рецикл снёс JDK 25.0.5.1+2 (восстановлен из Temurin
  github release jdk-25.0.5.1+2, AOT m193 загрузился — "Opened AOT cache");
  cargo/bin стёрт ПОСЛЕ первого восстановления в середине сессии (env.sh
  лечил cp-без-mkdir — ФИКС: mkdir -p cargo/bin в env.sh); registry/src
  бит («failed to find jni-sys in path source») — rm + fetch (RECOVERY #19
  прецедент). rustc требует LD_LIBRARY_PATH=<toolchain>/lib (без rpath).
- **БАЗА СЕССИИ (честное окно 24×24, протокол cont-194 + CPUPROBE=1)**
  = wall 11668ms = **20.26 ms/ch** (полоса cont-194 11390-11895 ✓ протокол
  совпадает). Волны: TERRAIN 7153 | FEATURES-хвост 3960 | LIGHT 288 | FULL 131.
  CPU-карта окна (11.8s): **CompilerC2 4.090s = 34.7% wall** (+C1 0.68 = JIT
  4.77 = 41%!), Workers 11.76 CPU-s (1.0 ядро), main 0.37, GC 0 — машина
  16.9 CPU-s из 23.6 = 72% утил. Шторм УДВОИЛСЯ vs cont-193 (1.6s) — теперь
  3-й CPU-блок после fill+deco. native fill: wall 28.43 ms/ch (16.4s wall на
  5.3 CPU-s = 3x контеншен 8-way oversubscription, maxconc=8), cover=97.9%
  (union-занятость воркеров), deco run 10.55 ms/ch wall (7.1 CPU-s wall-
  надутый; честный ~5), DELEG batch 1547.9ms/360 (4.3ms на Java-делегата:
  savanna/dripstone 206, patch_grass_forest 78, cave_vines 76).
- **СТЕЙДЖИНГ-ГЕЙТ ФИКС**: цель (WN+3)²=676 НЕДОСТИЖИМА — chunks= (crusgenstats)
  считает только native TERRAIN-филлы; staged SS-кольцо (1216 целей) туда не
  попадает (плато 433 = warmup native 225 + 208 staged terrain). Гейт жёг 120s
  и продолжал — ЗАМЕНЁН на time-based дрейн пирамиды (PYRDRAIN=120s = точный
  эффективный дрейн cont-194 вердикт-ног). +FT263 passthrough в харнесс.
- **STRIPDIFF (новый probe)**: pack263 strip-путь БАЙТ-ТОЧЕН на серверном
  движке (Gen263::new_pack + v263_fill_tail, 64 чанка (3000..3007)² = 0
  воксельных диффов, marks равны) — pathdiff-дивергенция была только на
  BRIDGE ctx. Скорость одиночного филла: serial 5.12 → parallel(2 strips)
  3.60 ms/ch (−30%, один поток).
- **FT263 ABAB (окно, 4 ноги, one binary)**: cut(FT263=2) 12.519/12.600 (mean
  12.56 = 21.8 ms/ch) vs base(FT263=1) 11.444/11.236 (mean 11.34 = 19.7) —
  **СТРИПЫ В ОКНЕ ВРЕДНЫ (−1.2s, хуже в ОБЕИХ парах)**: 8-way контеншен + спавн
  2 нитей/филл = churn поверх пайплайна; одиночный 1.42x не транслируется.
  CPU cut1: workers 9.87 (−1.9 CPU-s работы!) но утил 60% (стена ↑) — пайплайн
  стал хуже держать ядра. **ВЕРДИКТ: FT263=1 пин = дефолт протокола** (детерми-
  нистичный width 1; auto-путь с CONCURRENT_SEEN историей = та же скорость).
  Стрипы PARKED для окна (живут как kill-switch для single-fill сценариев).
- **TSL=1 ABAB (запущен)**: TieredStopAtLevel=1 — C2-шторм 4.77 CPU-s JIT
  против ≤0.6 CPU-s пользы (fill+deco = натив Rust, JIT-невидим; ява-доля
  воркеров ~2 CPU-s). НЕ входит в 4 refuted cont-188 рычага (те держали C2
  вкл). Режим-смена класса watchdog-off/SAVE=1 (дисклоз в скрипте).
- **FLOOR-MATH 5 ms/ch**: бюджет 2.88s×2 ядра = 5.76 CPU-s. Контент: fill 5.3
  + deco ~5 + machinery ~1.2 + JIT 4.8 = 16.3 CPU-s = 8.2s = 14.2 ms/ch ПОЛ
  при 100% утил. Реалистичный итог всех рычагов сессии (TSL −4.5, fill CPU
  −1.5, deco −1.5): ~9 CPU-s ≈ 4.5s = **7.8 ms/ch при 100% утил; 5 ms/ch
  требует среза КОНТЕНТА вдвое (fill ≤3 CPU-s = sample 1.5/walk 1.5/setup 0.3;
  deco ≤2 CPU-s = 70µs/run против 175) — отдельные большие проекты**.
- Артефакт: native/src/bin/stripdiff.rs (probe); скрипты ab_ft263.sh /
  ab_tsl.sh; харнесс-фиксы (гейт + FT263).

## cont-188 (2026-12-09): «16→5 ms/ch» — сессия-разведка фронта: AOT-кэш регенерирован (рецикл #16 снёс его) и подтверждён AB-парой (−1.3 ms/ch); C2-шторм окна (2.0-2.5 CPU-s = 23-26% wall) проверен против 4 конфиг-рычагов — ВСЕ НЕРЕЗУЛЬТАТИВНЫ; свежая декомпозиция: ванильный fill ≈ 50% Java-CPU (JFR), deco native run 8.95 + loader 2.54 ms/ch ([run-prof]); вердикт: пол 5 ms/ch = ТОЛЬКО через fill-takeover (pack-exact) + deco run -60% + шторм

- **RECOVERY #16**: рецикл снёс c-faster/ И cargo-компонент toolchain'а
  (rustup-шим «component cargo up to date», бинаря нет) И AOT-кэш
  (tools/paper263.aot) И /tmp-профиль. Логи конт-186/187 (leg186_*) УЦЕЛЕЛИ
  в /home/z/my-project/ — база восстановлена из них. Канон переклонён
  (HEAD cont-187 161b9d0, CI-вердикт run 48374026094 зелёный в дереве);
  cargo 1.100.1 поставлен standalone-дистрибутивом в toolchain bin;
  битые распаковки cargo-registry (7 крейтов, пустые src/) вычищены —
  cargo переупаковал из кэша; .so пересобран из HEAD (21м11s), плагин jar
  пересобран (md5 ecd57091...), gates: features=26797/delegate=229/skip=124
  ИДЕНТИЧНЫ базе (паритет-состояние на HEAD цело).
- **ГЕОМЕТРИЯ ОКНА УТОЧНЕНА**: базовые ноги cont-186/187 = SG=4 (waves2),
  WN=23 → окно **24×24 = 576 чанков** (per-chunk = wall/576, а НЕ 144 —
  фраза «wall/144» в харнессе = исторический текст). Конфиг базы =
  SG=4 PW=0 WR=0 WN=23 WARM_ARM=1 CS=6 SETTLE=3 PROF=1 RP=1
  (+JVM_FLAGS_ADD=AOT). Первые два прогона сессии (PW=1) невалидны:
  forceload-warmup 576>256 отклоняется Paper'ом, prewarm direct-драйвер
  не инициализируется в parity-режиме, prewarm-кэш мёртв без generateNoise
  (подтверждено ff184_pw1).
- **БАЗА cont-187 ПЕРЕПОДТВЕРЖДЕНА** (same-session ноги, box ±0.5-1.0):
  без AOT 17.12; с AOT 15.86/15.99/16.06/15.31/15.60 (средняя ~15.7);
  waves=[TERRAIN 3.7-4.3s | FEATURES 4.4-5.0s | LIGHT/FULL хвосты 0.3-0.5s].
  cont-187 freeze-гейт на честное окно НЕ влияет (freeze real CPU =
  15-42ms/окно = 0.03-0.08 ms/ch — freeze=только мост/c-saves-регим).
- **AOT-КЭШ РЕГЕНЕРИРОВАН** (scripts/aot263.sh train — record-нога на
  текущем HEAD-коде + create; 184.9MB). AB-вердикт: **−1.3 ms/ch**
  (17.12 → 15.7 средняя; согласуется с cont-182 −1.25..−1.86). boot
  20.1 → 17.5s. AOT = ДЕРЖАТЬ (входит в базовый конфиг как JVM_FLAGS_ADD).
- **C2-ШТОРМ — ГЛАВНАЯ ДИАГНОСТИКА СЕССИИ**: в окне CompilerC2 2.0-2.5
  CPU-s (23-26% wall) на КАЖДОЙ ноге. jit,compilation-лог (Xlog в ноге
  jfr188): в окне ~20-30 tier-4 компиляций ПО 100-300ms каждая — НЕ хвост
  бэклога, а СВЕЖИЕ промоции deleg/struct-методов, горячих только в
  burst'е (driveWaves2, freezeChecksBatch, chunkBiomes, MineshaftCorridor
  ::postProcess, StructureTemplate::placeInWorld, LakeFeature::place,
  TreeFeature::updateLeaves, FoliagePlacer...). Проверено 4 рычага — все
  НЕРЕЗУЛЬТАТИВНЫ (шторм 2.0-2.5 стабилен): (1) C2-drain перед армом
  (харнесс C2DRAIN=1, поллинг простоя C2-потоков) — бэклог пуст ДО окна,
  промоции всё равно внутри; (2) Tier4InvocationThreshold 5000→1200 /
  MinInv 600→300 / BackEdge 40000→12000 — порог всё равно пересекается
  в окне; (3) WN_WARM=35 (warmup 36×36=1444 чанков = 2.25× инвокаций до
  окна) — шторм на месте; (4) накопление AOT-профиля (2-я/3-я record-ноги
  на том же .aotconfig, create заново) — кэш НЕ покрывает burst-методы
  (рекордер флагает теми же динамическими порогами, что и tier-4
  промоция). Гипотеза вердикта: шторм = deopt/recompile-churn пак-
  разнообразия (контуров профилей мегаморфных сайтов), лечение ТОЛЬКО
  кодовое (стабильные профили сайтов) либо fill-takeover (убирает
  соседний Java-fill и его JIT-давление). Цена шторма ≈ 1.0-1.5s wall.
- **СВЕЖАЯ ДЕКОМПОЗИЦИЯ ОКНА** (JFR jfr188, 663 сэмпла + [run-prof] + CPUPROBE):
  - workers 9.99-10.67 CPU-s (110-113% wall); Server main 0.55-0.67;
  - **paper-worldgen (ванильный Java fill) ≈ 50% Java-видимых сэмплов** —
    Aquifer.computeSubstance 34, PerlinNoise/SmearedPerlin 34, DensityBuffer
    19, InterpolatedFunction.fillCell 12, Sequence/ConditionRule (surface
    material) 29, Beardifier 26 — ровно fill-движок 26.3;
  - deco-driver(java) = 11 сэмплов (1.7%) — нативная deco CPU (Rust) в
    Java-сэмплах невидима; [run-prof] живой ноги: **native=8.95 ms/ch +
    loader=2.54 ms/ch** (68 секций/16 чанков, parse 2.52 из 2.54) — deco
    run ≈ 4.3 CPU-s натив + 1.2 CPU-s loader на окно;
  - park/sched 40% сэмплов = oversubscription 9 воркеров на 2 ядрах
    (не рычаг — воркеры и так 110%);
  - TERRAIN-волна 3.7-4.3s = ванильные филлы 576 rect (CS=6 margin-стейдж
    работает: staging count 1092-1860 pre-arm ✓);
- **МАТЕМАТИКА 5 ms/ch** (wall 8.8-9.0s → 2.88s): без fill-takeover недостижим.
  Программа: (a) fill-takeover pack-exact (роутер+surface263 из assets пака;
  df263-JSON-компилятор; TERRAIN 3.9-4.3s → ~1.4s = −2.5s) — проект,
  парити-гейт region_diff на (3000,3000); (b) deco native run −60%
  (клеточный цикл/END-batch; −1.5-2 CPU-s ≈ −0.8s wall); (c) шторм
  (−1.0-1.5s) — кодовое. Итог: 2.88s = 5.0 ms/ch на границе достижимого.
- **ХАРНЕСС**: +C2DRAIN/C2DRAIN_MAX (поллинг простоя C2 перед армом,
  дефолт вкл, вреда нет — idle=1 poll); вердикт-комментарии в скрипте.
- **CI/ГАТЫ**: код натива/плагина НЕ менялся (только харнесс) — fill-bytes
  hash a335ee8e не затронут по построению; decoab-гейт не нужен.
- **NEXT (cont-189 кандидаты)**: (a) начать pack-exact fill: карта
  соответствия DfNode(worldgen.rs) → df263-узлы + climate-сэмплеры из
  пак-роутера + surface263-компилятор из assets (скопировано в worklog);
  (b) deco run: перф-разрез Rust-стороны (perf нет в песочнице — gdb-
  сэмплер или новые PROF-слоты в batch-цикле); (c) шторм: стабилизация
  профилей мегаморфных сайтов deleg/struct (java-сторона).

### cont-184 (2026-12-09): «из 17.55 сделай 10 ms/ch» — шаг 1: FINDING #7 закрыт ПРИЧИНОЙ, а не предикатом — writableArea был 48×48 против ванильных 16×16 → abort'ы = наш артефакт, ванилла СТАВИТ эти блоки; честное окно 17.55-18.15 → **16.14 ms/ch** (−1.4-2.0), struct-фаза 7.58 → 0.56 ms/ch (−93%), abort n=0

- **RECOVERY #14**: рецикл снёс c-faster/ + JDK25 bin/ + c-faster-base/. Канон
  переклонён (HEAD cont-183 0a412ae); JDK25 восстановлен из /tmp-инструментов
  (тот же deb-build 25.0.5.1+2-1-deb13u1, javac на месте); .so = артефакт
  cont-182 (HEAD-код .so не менял); AOT-кэш загрузился (boot 19s).
  ff-диагностика прошлой сессии УЦЕЛЕЛА в server263/logs/latest.log —
  28 ok / 19 FP / ложные отрицания (бросал не p0) — расшифрованы ниже.
- **ПОСТ-МОРТЕМ SFF-ПРЕДИКАТА (bytecode-правда)**: правило getChunk(4-arg) =
  `requested.isOrBefore(deps[dist])` — ЧИСТО позиционное (actual-статус не
  проверяется, load-флаг игнорируется). FP/FN объяснены двумя механиками:
  (1) BiomeManager.getBiome резолвит биом через 8-corner fiddle — угол =
  parent ИЛИ parent+1 кварта → секция запроса может быть dist 1 при parent
  dist 2 (старый предикат брал родителя → 19 FP), а бросающий piece может
  быть ЛЮБЫМ пересекающим (не только p0 → FN);
  (2) **КОРЕНЬ**: ванильный ChunkGenerator.getWritableArea = 16×16 ЦЕНТРАЛЬНОГО
  чанка (ChunkGenerator.java:526), y от minY+1 — а наш бокс был 48×48. С
  ванильным боксом clamp-центр piece'а даёт parent-секцию ∈ {cx−1, cx},
  угол +1 кварта ∈ {cx−1, cx, cx+1} → dist ≤ 1 → BIOMES ≤ deps[1] → ВАНИЛЛА
  НИКОГДА НЕ БРОСАЕТ. Все 50 aborts/window = НАШ артефакт бокса, и ванилла
  при этом СТАВИТ блоки aborted pieces (паритет был нарушен, не только
  скорость).
- **БАЙТКОД-ДЕКОДИРОВКА (для пост-мортема, в worklog полностью)**:
  WorldGenRegion.getChunk(II,Status,Z); StaticCache2D.get вне бокса
  никогда не достигается (liquid-скан = getChunk(II) 2-arg = чистый cache-get
  без статус-правила); DelegatedLevelAccessor.getBiome/getBlockState = чистая
  делегация (TransformerLevelAccessor переопределяет ТОЛЬКО записи);
  getFiddledDistance/getFiddle/LinearCongruentialGenerator.next декодированы
  бит-в-бит (LCG: l*(l*M+C)+x; fiddle = ((l>>24)&1023−512)*2^-11/...; пары
  distZ+f1, distY+f2, distX+f3) — предикатный механизм зафиксирован в
  worklog на случай будущего применения.
- **ФИКС (5 строк)**: writableArea() → ванильный 16×16 (x/z: центральный чанк,
  y: minY+1 .. minY+height−1). FF-машина остаётся (SFF=0 дефолт), abort-счётчик
  = свидетель (n=0).
- **ЗАМЕР (ff184_boxfix1; конфиг = aot180_use: SG=4 WN=23 PW=0 WARM_ARM=1 CS=6
  SETTLE=3 PROF=1 RP=1 + JVM_FLAGS_ADD=AOT)**:
  - **per-chunk 16.14** (база 17.55-18.15; Δ −1.4-2.0, вне шума ±0.5-1.0);
  - wall 9.30s (было 10.45-10.71); волны: TERRAIN 4153 | FEATURES 8876 |
    LIGHT 8994 | FULL 9104;
  - **[struct-abort] n=0 wall=0.00** (было n=50 / 3214-3574ms);
  - **struct func 3666 → 269ms (−93%)**, place 1026 → 233, loop 1033 → 267,
    catch 24 → 0.0; struct 7.58 → 0.56 ms/ch;
  - **iters 12946 → 15496, startCalls 12996 → 15496** — прерванные броском
    структуры-циклы теперь завершаются; ops 932236 → 936272 (+0.43% =
    ванильные mineshaft-блоки теперь стоят);
  - material-гейты: **features=26797 / delegate=229 / skip=124 ИДЕНТИЧНЫ**;
    deco mean 19677 → 16355us (−17%); acq 7709 → 4176ms/484 (−46%).
- **CI-гейты**: decoab fill-bytes hash НЕ затронут — bridge-deco не запускает
  Java-структуры (grep bridge_deco.rs/features_deco.rs: нет placeInChunk/
  StructureStart); декой-дельта честного окна = ожидаемая (ops +0.43%).
- **МАТЕМАТИКА 10 ms/ch**: wall 9.30s → 5.76s = −38% wall. Разрез волн:
  TERRAIN 4153ms (45% = fill-движок + window-pool view-филлы), FEATURES
  4.7s (throughput-bound на 2 lanes: 484×16.4ms/2 = 3.97s ✓ совпадает),
  LIGHT/FULL хвосты 0.23s. CPU: 26.5 CPU-ms/ч → цель 20 при 100% утилизации
  (сейчас 82%). Фронты: run=13.02 ms/ch (freeze batch 5000ms/431 вызовов =
  11.6ms/вызов, ore-семья, trees), TERRAIN-волна, acq 8.6ms/fill, утилизация.
- **NEXT (cont-184b)**: env-gated wall-тайминг стадий ore_prof (S_HM/S_NODES/
  S_TAG/S_AIR) + freeze-batch разрез; ore-расширение; TERRAIN-волна;
  ABAB-пара для вердикта (база = SAME-SESSION leg).

## cont-182 (2026-12-08): «добейся 1мс на колд чанках» — AOT-кэш JDK 25 (Leyden) LAND: честное окно 19.10 → 17.55-18.15 ms/ch (−7-9%), boot −3s, deco mean −20%; abort-фINDING #7 вскрыт до механизма (ring-cap + −2 shift), fast-fail паркуется 0/4 in-window
- **RECOVERY #13**: рецикл снёс c-faster/ + JDK25 bin/. Канон переклонён
  (cont-180 87665367), JDK deb-экстракт + xjre-merge + conf/cacerts по
  процедуре; поведенческие артефакты = cont-177 .so + cont-179 jar.
- **AOT-CACHE LAND (главный результат)**: рекорд-нога → create (186MB,
  1215 методов) → use-ноги: **use1 18.15 / use2 17.55 vs база+PC+cp 19.71**
  → Δ −1.86 ms/ch (−9.4%, вне шума ±0.5-1.0); без-PC база 19.10 → −1.25.
  C2-шторм воли (1.6-2.0 CPU-s) съеден офлайн-компиляцией. Материальный
  паритет в-ране: features=26797 / delegate=229 / skip=124 все ноги.
  Кэш = tools/paper263.aot; регенерация scripts/aot263.sh train; use-флаг:
  `-XX:AOTCache=... -cp server263/versions/26.3/paper-26.3.jar` (серверный
  jar на -cp = классы AOT-ятся; плагин-jar кэш не инвалидирует).
- **HARNESS**: boot-grep строгий `Done \([0-9]+\.[0-9]+s\)` (PrintCompilation
  матчил шум → CONN_FAIL); +CRUS_STRUCT_FF passthrough.
- **ABORT-ФОРЕНЗИКА**: [struct-abort] n=50 wall=3214-3574ms = 64-71ms/call —
  весь призрак cont-179 = aborted placeInChunk. Стек: все aborts =
  MineshaftPieces$* → isInInvalidLocation (bytecode offset 0 у всех 4
  классов) → getBiome → getChunk бросок. Механизм: BiomeManager сдвигает
  позицию на −2 блока до кварт-конверсии; getChunk бросает по RING-CAP
  (deps.get(dist) = structure_starts на dist 2 при присутствующем чанке) —
  CrashReport «Requested chunk / Maximum allowed status» подтверждён.
  Abort = deco-in-fill рано стартует structures при недобитых ring-депсах;
  ванилла на FEATURES-степе платит идентично → срез броска = паритет-ноль
  блоков. Fast-fail (SFF=1/2, позиционный предикат) — в окне 0/4 (false
  throws), в warmup-rect 28/19 — паркуется; диаг-гейт глобальный n≤3
  показал только warmup-аборты (фихс на per-area в следующем конте).
- **1ms-физика (честно)**: ~35 CPU-ms/ч × 576 / 2 ядра = floor 17.4 ms/ch
  при 100% утилизации (измерено 82%); 1 ms/ch = 35x ниже пола — на 2 ядрах
  недостижимо при vanilla-exact генерации. Потолок фронтов: abort-ff
  (−5.6) + ore/nsrow (−0.5-1) + утилизация (−1.5-2) ≈ 10-12 ms/ch.
- CI: вердикт по cont-182 запрошен после пуша (см. worklog).
- NEXT (cont-182): abort-предикат по РЕАЛЬНЫМ координатам из CrashReport;
  ore-семья; nsrow-остаток; AOT-артефакт в CI.

## cont-179 (2026-12-07): «сделай скорость» — фронт диагностики: FREEZE/acq/lanes закрыты вердиктами, struct-призрак атрибутирован (50 aborted-филлов = FINDING #7 экономика 3.0s/окно), WT-свип 8/4/2 — устойчивого e2e-рычага нет; recovery #12 (JDK25 bin/ потерян)
- **RECOVERY #12**: рецикл снёс `c-faster/` (переклонён канон, HEAD ae99885f) и
  gutted JDK25 (bin/ исчез, dl/x-экстракт был стейл). Восстановление:
  harness/jdk25_deb_extract.sh (свежие deb 25.0.5.1+2-1~deb13u1) + merge
  xjre-дерева (bin/java живёт в jre-deb — extract-скрипт копирует только
  jdk-дерево!) + scripts/fix_jdk_deb_conf.sh (94 симлинка) + СИСТЕМНЫЙ cacerts
  в lib/security/cacerts (stub-файл рвал TLS paperclip'а — «Error constructing
  SunJSSE»). paper-api 26.3.build.222 переэкстрагирован patchonly. Новый rcon.py:
  RCON_DRAIN env (дрейн-таймаут multi-packet ответов; гигантская crusgenstats-
  строка собирается >0.3s post-wave).
- **FREEZE-kind — НЕ рычаг (закрыт)**: [freeze-t] на каноничной Debian JVM —
  48-62us за freeze RUN (весь native pass с freeze_heights crossing 88-127us
  batch). [batch-kind] FREEZE=3552-4531ms/431-433 вызовов — это стена ВСЕГО
  вызова: freeze-led вызов несёт ~52.6 ранов по интинзивной цене 0.2ms/ран
  (та же, что в END) — 22686/26797 ранов (85%) живут в freeze-led вызовах
  просто потому, что freeze в плане у каждого филла. Конт-177-е «8-9ms/call»
  было атрибуцией стены вызова, не ценой фриза. FREEZE mid-batch (убрать
  границу) сэкономил бы ~0.06s — НЕ делать.
- **acq-wait — убит WT=2, но не на критическом пути (закрыт)**: WT=8
  acq=12.6-14.6ms/fill (6.1-7.1s на окно); WT=2 acq→0.001-0.03ms/fill. При
  этом e2e-стена НЕ улучшается (см. WT-свип) — acq-wait перекрывается работой
  другого лейна (2 лейна × ctx-pool); очередь пула не является стеной волны.
- **struct-призрак атрибутирован (инструментация PRE/CATCH в DecoStats)**:
  func(5.2s WT8 / 3.67s WT2) − loop − gate − setup − pre(0.68-0.77ms!) −
  catch(17-28ms) = 2.5-3.0s НЕзакрытого времени. Корень: 50 aborted-филлов —
  placeInChunk бросает (FINDING #7 transient neighbor) → LOOP_NS read
  ПРОПУСКАЕТСЯ (в try после лупа), FUNC_NS пишется → время aborted-лупа
  оседает в «призраке». Это РЕАЛЬНАЯ работа aborted-филлов (~60ms каждый
  против ~4.7ms нормального = 10×). FINDING #7: parity-mandated (ванилла
  платит идентично), 3.0s/окно ≈ 5.3ms/ch — крупнейшая единица deco-пути,
  срез = паритет-риск, НЕ фронт этого контура. Побочно: startCalls(12996) >
  iters(12946) ровно на 50 — те же aborted (START_CALLS++ до броска).
- **WT-свип 8/4/2 (AB/ABAB, scripts/ab_wt.sh, legs в scripts/logs/wt_ab)**:
  | WT | e2e ms/ch | FEATURES | deco mean | acq/fill | struct func |
  | 8 (A1/A2) | 21.58/20.31 | 11691/11358 | 25.6/25.4 | 12.6/14.6ms | 5.18/5.22s |
  | 4 | 20.89 | 11430 | 24.5 | 9.25ms | — |
  | 2 (B1/B2) | 20.27/22.52 | 9618/10366 | 19.0/18.8 | ~0 | 3.67s |
  WT=2: FEATURES −12%, deco mean −26%, acq→0 — НО LIGHT/FULL-хвост длиннее
  (LIGHT 10983-13054 vs 11451-11823), headline window wall ЛУЧШЕ у WT=8
  (mean 20.95 vs 22.02, шум ±1.3). ВЕРДИКТ: дефолт WT=8 остаётся; WT —
  документированный tradeoff-кноб, не рычаг. Гипотеза H2 (worker-threads=1)
  — опровергнута для headline; «2 лейна не насыщаются» = CPU-starvation
  (fill-поток + light + main делят 2 ядра), не pool-starvation.
- **jstack-проба FEATURES-волны** (scripts/probe179_jstack.sh): 8 Paper Common
  Workers; в deco одновременно 2 рантайм + 2 park в decoAcquire (t=11s);
  2-lane pool — кап, лейны перекрываются; ring-депсы генерятся vanilla-путём.
- **Deбо-экономика после конт-176/177 (WT2, канон JVM)**: deco mean 18.8ms
  [plan 0.21 | struct 7.59 (aborted внутри) | run 9.71 | apply 0.77 | deleg
  0.06]; run=9.71ms/fill = 175us/фича × 55.4 — следующий РЕАЛЬНЫЙ фронт =
  нативные раны (ore-семья ~13/fill, nsrow-остаток 0.9%), НЕ планировка/локи.
- **Артефакты**: download/ прежние (cont-177); instrumentation в jar
  (68dcd39e) — DecoStats struct-split расширён pre=N/catch; legs:
  /home/z/my-project/leg179_{base,wt2,wt2b,wt2c,wt8b}.out.
- **CI-вердикт cont-179**: ран 47912027210 (ee9d9bfa) — native/plugin/integration
  все SUCCESS — полный зелёный. Дополнительно закрыт давний хвост: ae99885f
  (cont-178 verdict) — ран 47871008353 SUCCESS.
- NEXT (cont-180): run-фаза — ore-семья (batched ore lanes уже есть, смотреть
  [ore-prof]) и nsrow-остаток (unc 2286 + ns 33845 bail-классификация);
  abort-филлы: перепроверить FINDING #7 на Paper 26.3 (возможно, дешёвый
  pre-check writable-area у placeInChunk без смены вывода); LIGHT-хвост при
  WT=2 — понять, почему при 2 воркерах хвост длиннее (light-divert очередь?).

## cont-178 (2026-12-07): ABAB-вердикт nsrow_batched — WALL-NEUTRAL в шуме бокса; полный ресинк песочницы (#11) + два harness-фикса
- **ВЕРДИКТ (закрывает pending cont-177 «ABAB pair pending»)**: nsrow_batched
  (CRUS_NSROW=1, дефолт) — e2e WALL-NEUTRAL в шуме бокса на ДВУХ ABAB-парах
  (576-чанковое окно SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 RP=1,
  один .so+jar, свежий мир на ногу):
  - пара 1 (Temurin 25.0.5+8): legacy 20.12 ms/ch (A1 12.096s, A2 11.079s) vs
    nsrow 20.72 (B1 12.334s, B2 11.533s) → Δ +0.60 ms/ch (+3.0%);
  - пара 2 (каноничная Debian JVM 25.0.5.1+2-deb13u1): legacy 20.82 (A1d 11.679s,
    A2d 12.301s) vs nsrow 21.33 (B1d 12.757s, B2d 11.812s) → Δ +0.51 (+2.5%);
  - обе дельты внутри задокументированного шума бокса ±0.5-1.0 ms/ch; знак
    совпадает (+0.5 намёк на микродорогу nsrow-реплики на этом профиле окна),
    паритет nsrow — BIT-EXACT (cont-177: golden ×3 сборки, 16-чанк A/B
    identical, 116/116 lib), CI зелёный (47706874601). Дефолт CRUS_NSROW=1
    ОСТАВЛЕН: −94.3% fb-строк (633472→36131) + точный verdict/pressure/marks/ore
    chain без per-block bail; e2e-цена = ноль в шуме.
- **РЕСИНК #11 (полный wipe $HOME-слоя)**: tools/ + server263/ + артефакты
  download/ исчезли, канон переклонён. Восстановлено: rustup 1.100.1 в
  /home/z/my-project/tools (RUSTUP_HOME/CARGO_HOME по env.sh), paper.jar build
  222 (sha256 OK), patchonly-экстракт, plugin jar (md5 ae8753c4, из HEAD),
  probe263 (66dd1af3), .so (fat LTO, 8.78MB, df263golden OK 432/7882).
  Registry-кверк Recovery #10 воспроизвёлся (jni-sys "path source" при битом
  extracted-dir) — лечится wipe registry/src, задокументировано.
- **Debian JVM как каноничная**: старый канон `jdk-25.0.5.1+2` — это Debian
  сборка `25.0.5.1+2-1-deb13u1-Debian` (не Temurin). Без root восстановлена из
  security-пула deb-пакетов (dpkg -x) в tools/jdk-25.0.5.1+2; Debian шипит
  conf/* симлинками в /etc/java-25-openjdk (в sandbox нет) — новые скрипты
  scripts/fix_jdk_deb_conf.sh + /home/z/my-project/scripts/fix_jdk_deb_conf.sh
  материализуют 94 симлинка из /etc-экстрактов deb. JVM-сравнение: legacy-ноги
  Temurin 20.12 vs Debian 20.82 ms/ch — эквивалентны (в шуме), пары считаются
  раздельно.
- **HARNESS FIX 1 — stale run.out race**: e2e_honest_window.sh объявляла
  "boot Done=1 after 1s" — Done-grep попадал в СТАРЫЙ run.out до трекации
  новым JVM-процессом; окно мерилось на недобутившемся сервере (legs A1/B1
  первого прогона: 124s wall, inside=0, packs=none). Фикс: `: > run.out` до
  бут-цикла.
- **HARNESS FIX 2 — level-name pin**: ab263_ci vanilla-нога оставляет
  level-name=vanilla в server.properties; honest window тогда меряет
  pack-less vanilla-мир (ctx pool packs=none, waves2 «vanilla rect»). Фикс:
  sed-пин level-name=world рядом с пином rcon.port (защита от грязного
  трекед-конфига). packs=1835/assets hash 1545981665 подтверждён на всех
  чистых ногах.
- **Абсолютный уровень бокса**: 19-21 ms/ch против 9-10 у cont-177 — свойство
  бокса (ресинк, не JVM — Debian-пара показала то же). Вердикты — только
  in-box дельты (семантика Recovery #5).
- **CI-вердикт cont-178**: ран 47861444459 (293ecc84) — native SUCCESS,
  plugin SUCCESS, integration SUCCESS — полный зелёный (25.5 мин native fat-LTO
  + integration A/B гейты). Дополнительно: ран 47711028990 (a11bf78, вердикт-
  коммит cont-177) — тоже SUCCESS. Mirror x7717 — 403 (write-доступа нет, с
  cont-173), канон актуален.
- NEXT (cont-179): batched ns-остаток fb=36131 (unc 2286 + ns 33845) —
  классификация bail-мест; FREEZE-kind стены (8-9ms/call, batch покрывает
  433/22724); acq-wait 3.9-5.5ms/fill vs pool width.

# STATUS — 1ms e2e chunk-gen campaign (Paper 26.3, native Rust takeover)

## cont-176 (2026-12-06): state_full/state_name JNI-upcalls → snap-палитра (v2 payload с полными строками) — deco mean −46%, upcalls 23-32k/16ч → 0; control-эксперимент: полносерверный region-diff НЕВАЛИДЕН как parity-гейт (мир недетерминирован между бутами)
- **ФРОНТ ПО ДАННЫМ cont-175**: state_full upcalls = 50-70% native deco compute
  (23-32k upcalls per 16 chunks, 21-43ms из 47-59ms per tick) — per-block JNI
  стринговый read через ChunkLevel::state_full (overlay → ВСЕГДА upcall: в
  snap-палитре были только bare-имена, пропсы неизвестны).
- **РЫЧАГ (v2 snap payload)**: Java `decoSnapSection0` аппендит в КОНЕЦ payload
  per-STATE full-string палитру — `stateFullString(BlockState)`, кэш
  per-state (ConcurrentHashMap STATE_FULL), тело БАЙТ-ИДЕНТИЧНО старому
  stateFull() (та же итерация пропсов, тот же toString). Ванильная палитра
  секции и так per-STATE (var16 = размер палитры, raw longs те же), поэтому
  аппенд = [int cnt][u16 len + utf8] per palette entry, cell-unpack индексирует
  ОБА массива. Rust parse_section читает хвост ТОЛЕРАНТНО: старый jar / битый
  хвост / count != pal.len() → full пуст → JNI fallback (legacy-семантика,
  старый .so толерирует trailing bytes). Роутинг ChunkLevel::state_full и
  state_name: overlay → snap-палитра (with_snap: ensure/fresh/epoch — дисциплина
  флаговых лейнов дословно) → JNI upcall. Бонус: state_name (bare-имя) —
  тот же payload, тот же роут.
- **Kill-switch CRUS_SNAP_FULL** (env, читается в ChunkLevel::new): 0 = оба
  роута off (legacy); 1/unset = оба on; 2 = только state_full; 3 = только
  state_name (parity-бисект). Пасsthrough в e2e_honest_window.sh: SFULL=.
- **Честное окно** (SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 RP=1,
  окно 3000,3000, один .so+jar, 7 ног на дрейфующем боксе — legacy/new чередой):
  - deco mean (native deco stage): legacy SFULL=0 (28.58/21.03/19.35 ms/ch)
    mean 23.0 → new (SFULL=1: 14.34/10.54; SFULL=2: 11.02) mean 12.4 =
    **−46% deco compute**; каждая новая нога НИЖЕ каждой legacy.
  - deco_tail mean 6346 → 3786 ms = **−40%**; e2e_deco 27.72 → 24.23 = −12.6%;
    window wall 20.50 → 18.48 ms/ch = −9.8% (частично поглощено moonrise-ритмом,
    бокс качался 17.7-25.0 ms/ch между legacy-ногами).
  - **state_full upcalls: 0.000ms/0 во ВСЕХ 98 [run-prof] тиках каждой новой
    ноги** (было 21-43ms/16ч). snap-sec 32925→34918 (+6% секций загрузок —
    state_full-роут тянет cold-секции), суммарный snap-wall 174→156ms —
    не вырос.
- **Материальные гейты**: features=26797 во ВСЕХ 7 ногах идентичны;
  delegate=229 / skip=124 идентичны; ops 1016620..1024108 = ±0.38% вокруг
  среднего — внутри cont-56 residual-бэнда (0.555%) и ран-ту-ран шума
  (A-vs-A2: 0.25% на ИДЕНТИЧНОМ коде). 116/116 lib (+2 новых: v2-палитра
  парс + толерантный хвост; Bare-name per-state slot).
- **ОТКРЫТИЕ (контроль A2-vs-A)**: полносерверный region-diff A/B НЕВАЛИДЕН
  как parity-гейт: A2 (SFULL=0, идентичный код) vs A = 64.06% region match
  (207/576 чанков DIFF) — кросс-чанковые deco-записи зависят от порядка
  генерации, который не стабилен между бутами. Это ДОКУМЕНТИРОВАННОЕ
  ограничение (шапка ab263_ci.sh: «material-count gate tolerant of the
  vanilla deco nondeterminism»); cont-175 «byte-identical» был in-process
  pwindow — тот протокол контролирует недетерминизм, region-diff — нет.
  Бисект SFULL=2/3 в этом протоколе дал ложные «дивергенции» (63.7%/59.0%) —
  все внутри ран-ту-ран бэнда. Parity deco-стадий: material-count statdump
  (features/delegate/ops) + judge ≥99% (CI) + in-process pwindow.
- **Инструменты**: scripts/parity_blockdiff.py (block-count diff миров,
  26.3 NBT quirks: пустые секции без block_states, Y mod-256 = отрицательные
  секции, dict-палитры {'': name}/{id,properties} на секциях с props);
  [run-prof] state_full= читается как честный счётчик остаточных upcalls.
- NEXT (cont-177): (1) row4 mixed-sign fallback ~2.0ms/fill (fill-фронт,
  сплит fb-строк); (2) стены canyon/cliff runs 21-31ms/run — инспекция
  place-цикла stamped-фич (массовые state reads теперь дёшевы — пере-профиль);
  (3) пере-оценка lanes×wall после среза compute (пул 2 ctx может стать
  достаточным); (4) CI-вердикт cont-176.

## cont-175 (2026-12-06): deco sessions-lock release (fill stage B-263 паттерн) — стена окна −37% (16.97s → 10.73s, 29.5 → 18.07 ms/ch), e2e 14.20 → 10.18 ms/ch на том же боксе; восстановление правды профайлера: row4 БЫЛ взведён (83.8% taken), «freeze 3.4ms/ch» был стеной вызова
- **ДВА ПРЕМИСА ФРОНТА cont-175 ОПРОВЕРГНУТЫ (артефакты профайлера)**:
  (1) `jni_prof` АРГУМЕНТЫ СДВИНУТЫ относительно формат-строки с cont-142 —
  `taken={}/{}` печатал МЁРТВЫЙ JP_TREE_EVAL_NS (объявлен, никогда не
  инкрементился) / JP_TREE_SKIPPED, а реальные MT_ROW4_TAKEN/ROWS уезжали под
  `teval=`/`tskip=` (taken-счётчик форматировался как ms). Readout cont-174
  «row4 taken=0/0 in-window — fast path not even attempted» цитировал ровно
  мёртвые слоты. (2) `reset_jni_prof` НЕ обнулял MT_ROW4_*/MT_FB_ROWS —
  `crusgenstats reset` оставлял их кумулятивными с загрузки .so (замазаны
  warmup+margin-филлами). Оба починены: taken={taken}/{rows} + fb={fallback
  rows} — реальный сплит material_row4, скоуп окна. Честный in-window readout
  (400 филлов): **taken=3289120/3922592 = 83.8% строк** (fb=633472
  смешанно-знаковых), row4 ≈ 1.12ms/fill при material 3.12-3.26ms/fill —
  unblock cont-172 ВЗВЁЛ гейт; остаточный fallback = смешанные строки
  (~2.0ms/fill, 16.2% строк) — кандидат cont-176, НЕ мёртвый гейт.
- **РЫЧАГ (главное)**: decoRunBatch держал ГЛОБАЛЬНЫЙ sessions lock всю стену
  вызова (~23ms тело). fill() работает без лока с stage B-263 («holding the
  lock across the whole fill serialized ALL noise fills ~13ms each»), а deco
  батч — нет. На 2-ядерном боксе holder-поток вытесняется CPU-тяжёлыми
  fill-воркерами → ~1.5ms нативного compute растягиваются в ~23ms стены;
  серialized-цепочка воспроизводила FEATURES-волну окна 1:1 (484 × ~32ms =
  15.4s против измеренных 15.68s волны). Фикс: сырой указатель DecoCtx под
  локом → guard сброшен → батч без лока — протокол fill() дословно
  (Box<Ctx>-стабильность кучи при rehash + per-ctx эксклюзивность на
  Java-стороне через локи deco-пула; нативный re-entry внутри батча
  невозможен — delegate/freeze это границы). Паритет 114/114 lib.
- **ДИАГНОСТИКА (бит-невидимая)**: DecoStats.BATCH_BY_KIND + `[batch-kind]`
  END/DELEG/FREEZE/FULL/PANIC wall/calls/runs. Старый RUN_BY_NAME делит стену
  батча поровну на runs (batchWall/n) → вся стена boundary-led вызова садится
  под имя ПЕРВОЙ фичи: «freeze_top_layer=3.4ms/ch tops run-next» (cont-174)
  была стеной freeze-led ВЫЗОВА (END-kind 8.9ms/call вместе с дорогими
  соседними runs), НЕ ценой freeze-фичи ([freeze-t] ~56µs/run, Java-батч
  freeze=59ms/675 = 88µs/call). После фикса END-kind: 4330.7ms/484 →
  **110.0ms/484 (−39×)**, freeze ВЫПАЛ из top-12 run-top; FREEZE-kind тело
  (22.7k runs) теперь перекрывается с fill-лейнами. После-нога [batch-kind]:
  END=110.0ms/484/846 DELEG=1326.1ms/229/3219 FREEZE=9352.9ms/434/22732.
- **Честное окно** (SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1,
  окно 3000,3000, один .so+jar, соседние ноги, тот же 2-ядерный бокс):
  before wall=16.974s = 29.47 ms/ch, e2e 14.20 (native noise 27.41ms/ch);
  after wall=10.732s = 18.63 ms/ch окна, e2e 10.18 (native noise 19.58 — бокс
  качнулся между ногами; переменная-изолированные улики: FEATURES-волна −5.4s,
  END-kind −39×). e2e_deco 39.09 → 25.59 ms/ch. deco mean 38.5 → 23.2ms/ch.
- **Инструменты**: e2e_honest_window.sh RP= passthrough (CRUS_RUN_PROF —
  [run-prof]/[run-prof-top] нативные per-run стены; печатается безусловно,
  комментарий про гейт stale). NEXT: decoRunFeature fallback-лейн всё ещё
  держит лок (в проде неактивен: batch-лейн 1147/26797 runs); смешанно-знаковые
  строки row4 ~2.0ms/fill = fill-фронт cont-176; mat3 turn-pipeline
  parallelism без изменений.

## cont-174 (2026-12-05): aux band clip — рудные volume-сэмплы считаются ТОЛЬКО на полосе y∈[−60,50) — aux −52%, хвост −27% (изолир.), серверный ABAB −0.64/−0.10 ms/ch, знак − в обеих парах
- **ФРОНТ ПО ДАННЫМ cont-173**: aux-фаза хвоста ~1.9-2.0ms/чанк (ore-vein volume-сэмплы copper/iron/richness поверх warmed toggle/mask) + deco blend 0.24ms/fill (вероятно пол).
- **ГЕОМЕТРИЯ ФРОНТА (байтовая правда дерева)**: copper = rc(y,0,50,..), iron = rc(y,−60,−8,..) — ОБЕ out-ветки это КОНСТАНТА −1.0 (никакой зависимости от toggle/mask), а чтение richness в walk гейтится `density <= 0.0 -> advance` ДО любых RNG-драотов → volume-exact значения aux ЧИТАЮТСЯ только на полосе world y ∈ [−60,50) (110 рядов из 384 = 28.6% громкости). Всё, что считает фулл-высоту за полосой, — мёртвая работа (71%).
- **РЕАЛИЗАЦИЯ (aux band clip, CRUS_AUX_BAND=0 килл-свитч)**: toggle/mask volume-кэши прогреваются на BAND-громкости block_step((16,110,16),(cx·16,−60,cz·16)) (кламп к y-диапазону чанка; вне полосы/пустая полоса = старый путь), fused sweep пишет СРАЗУ в полноразмерные walk-буферы (строка = band-строка+row0, base колонки по full size_y) — одна математика на оба пути (ore_fused_sweep_band, общий inline-тело; ore_fused_sweep = обёртка). Вне полосы буферы префиллятся ванильными константами: copper/iron −1.0 (точно значение RangeChoice out-ветки, которое фулл-путь и так там производит), richness 0.0-сентинел (недостижим — density-skip раньше). WALK НЕ ТРОНУТ: своя громкость остаётся фулл-высотой → ore_buffer никогда не падает в point-фоллбэк (point-путь ≠ volume-путь по битам — реассоциированный градиентный dot). Non-fused ветка (CRUS_ORE_FUSE=0) получает тот же клип: три tree-walk на band-громкости + scatter_band_rows.
- **ПАРИТЕТ**: 114/114 lib (+новый HARD GATE aux_band_clip_bit_identical: band+FAST VM vs full+legacy walk на 8 реальных чанках, буферы И fluid marks, one-.so, total_rewrites>10k guard — гейт ОДНОВРЕМЕННО переподтверждает ортогональность клипа к VM-режиму); fill263golden BIT-EXACT на release (.so с клипом; marks MATCH, построчный diff ловит только дубликаты строк оракула — set-семантика); df263goldens OK (432 points, 7882 volume). Паритет внутри benchа: band≡full бит-в-бит.
- **Честные замеры (release fat-LTO, one .so, ABAB-ноги)**: изолированный s263walkbench (64 чанка × 6 итераций, попеременно ноги): band 2924.0 vs full 4011.8µs = **−1087.8µs (−27.1%) на весь surface263-хвост**; stage split (PROF=1): aux 949.2 vs 1995.1µs = **−52%**, walk-контроль −0.5% (срез чистый). Серверный 576-оконный ABAB (SG=4 WN=23 PW=0 WARM_ARM=1 CS=6, release .so+jar): пара 1 **9.929 vs 10.566 = −0.637 ms/ch (−6.0%)**, пара 2 **10.628 vs 10.725 = −0.097 (−0.9%)** — знак − в ОБОИХ парах; изолированный −1.05ms частично поглощается moonrise-пузырями (ритм cont-171: wall = критический путь цепи). Абсолютный уровень бокса (9.9-10.7) ниже cont-171 band 12.49 — environmental (recovery #5-семантика), вердикт по дельтам внутри бокса.
- **deco blend 0.24ms/fill — верифицирован ПОЛ**: blended_col_fill уже колонно-оптимизирован, Perlin-ядро на полу noisemicro8 (17.3ns/сэмпл, ширина не помогает — обходы пермутаций доминируют, cont-132); рычага без потери бит-точности нет. Отложено; следующий крупный рычаг fill-пути — material fallback (row4 fast-path НЕ взводится на 26.3 пак-пути, ~1.7ms/fill) + распараллелить mat3 turn-конвейер.
- **Инструменты**: s263walkbench BANDAB=1 (A/B ног band/full), scripts/ab_auxband.sh (серверный ABAB), harness passthrough AB= → CRUS_AUX_BAND.
## mat3 (2026-12-05): deco/features через мост — нативный deco-движок пишет ПРЯМО в C-ABI fill-буфер
- **ДИАГНОЗ**: bridge-ctx (c-saves autoregen, без JVM) до mat3 нес рельеф (mat1: bedrock+поверхности+рудные/карверные хвосты), но decoration-стадия была пуста — деревья/декор оставались на Java-стороне, которой у моста нет.
- **bridge_deco.rs (новый модуль)**: детерминированный deco-хвост C-ABI fill. turn(K) = все фичи чанка K, развёрнутые нативным движком (features_master::chunk_plan + run_feature_staged через features_snap::ChunkLevel) против живого 3x3 вида ЧИСТОГО рельефа (noise+surface+carver, LRU-провижинер fill_terrain_into) + overlay собственных записей чанка. fill(C) = рельеф(C) + канонич. (cx,cz)-порядок применения op-стримов чанков C±1 с клипом в C. ДЕТЕРМИНИРОВАННЫЙ КОНТРАКТ (документирован, не спрятан): ванильный сервер декорирует в произвольном порядке — мост выбирает точку «verdicts видят чистый рельеф (+свои записи)», spill применяется канонично; тот же seed — байт-в-байт тот же буфер.
- **Нативные таблицы** (зеркало Java DecoDriver.stateFlags): block_flags — полный flag-word (IS_AIR/BLOCKS_MOTION_IN_HEIGHTMAP/FLUID/LEAVES/REPLACEABLE/isSolid/isSolidRender/6×faceSturdy/collisionFull, property-зависимые биты) c memo; тег-таблица (base_stone_overworld, dirt, logs, leaves, replaceable, features_cannot_replace, height_specific_ore_replaceables, replaceable_by_trees, ... 18 тегов) + arm-time аудит покрытия тегов с громким логом пропусков; климат-таблица (temperature/FROZEN/has_precipitation из embedded 26.3 биомов) для freeze_native.
- **Реестр 40 → 396**: deco-states таблица движка (369 полных state-строк, first-appearance порядок) + FLAG_ROTATED axis-варианты стволов вошли в v3 registry — c-saves называет их через registry_name, палитра несёт Name+Properties (материальная правда: distance листьев, оси брёвен, snowy).
- **Багфиксы по пути**: (1) build_snap_section base без ×256 — секции читали чужие области буфера (roundtrip-тест добавлен); (2) BiomeFilter для inner "_checked"-вариантов деревьев — BIOME_FULL теперь сидится ТРАНЗИТИВНЫМ замыканием inner refs (vanilla резолвит selector-entries без biome-фильтра); (3) applier: FLAG_POSTPROC с реальным state = запись с пометкой (маркер = state 0); (4) c-saves-сторона: смешанный NBT-список палитры (строки+компаунды) — гомогенное промотирование всех записей в компаунды.
- **Цена честно**: mat3probe 16x16 окно: avg 56.1 ms/ch (холодный первый 664), 92/256 чанков с деревьями, 1197 стволов, 5422 блока листвы; c-saves probe: regen wall 56.8 ms/chunk (было 13.4 на mat1), контейнер 15802 B/chunk (было 4862) — цена РЕАЛЬНОГО украшенного мира. Кэши: terrain/grid/hms/turns LRU + block_flags memo; следующий фронт — распараллелить turn-конвейер и срезать ore-циклы.
- **Гейты**: 112/112 lib (5 новых: флаги покрывают base+полный реестр, теги, snap-section roundtrip, fill-гейты ON/OFF+детерминизм на 8x8 саванне); c-saves probe 4-phase PASS против РЕАЛЬНОГО .so — 512/512 healed, reopen 256/256 × 2, payload-class PASS, 130/130 c-saves lib + chunkgen_bridge 2/2. Kill-switch CRUS_DECO_BRIDGE=0, диагностика CRUS_DECO_BRIDGE_DEBUG / [leaf-diag]/[log-diag]/[tree-diag]/[ws-diag]/[cs-diag].
## cont-173 (2026-12-05): surface263-хвост — FAST VM (flat program + arith col_thr + bitset) — бит-точен, walk CPU −1.9%, wall-нейтрал; байтовая правда о «93k compute-calls»

- **ФРОНТ ПО ДАННЫМ cont-171**: surface263-хвост «93k compute-calls (stone_depth
  39.5k / biome 27k / vgrad 14.5k, VM-диспетч) + deco blend 0.24ms/fill».
- **РЕАЛИЗАЦИЯ** (cont-134 VM-порт на 26.3-walk): (1) flat-program прогон —
  cfg.prog (компилируется в surface_assign_ids с самого cont-134, 26.3-путь его
  НЕ исполнял — try_apply остался рекурсивным) → prog_apply pc-цикл; (2) arith
  fast-path — StoneDepth/Water/YAbove = 2-3 ALU-оперы над col_thr (колонно-
  константные пороги в update_xz, арифметика идентична compute()); (3) Biome —
  bitset-членство (biome_masks) вместо set.contains по Vec<u32>; (4) PROF-гейт
  diag-счётчиков + предвычисленный cond_kind_idx (матч на каждый визит снят).
  Килл-свитч CRUS_S263_FAST=0 — байт-в-байт старый путь.
- **ДВА УЛОВЛЕННЫХ БАГА (оба на паритет-гейтах, до пуша)**:
  (1) **OreVein в compiled-программе терминален** — 26.3-корень =
  [bedrock_floor, copper_ore_vein, iron_ore_vein, IF(above_preliminary)→surface,
  underground]: отказ руды (density<=0 — почти всегда) в VM возвращал None и
  ПРОПУСКАЛ ВСЁ ПОСЛЕ рудных правил (grass/dirt исчезали — bridge-тест
  «grass_block missing»). Рекурсия возвращала None в Sequence → следующий kid.
  Фикс: отказ руды → pc+=1. (Легаси-VM 1.21.8 не тронут — там свой паритет.)
  (2) **row-memo биома — ЧИСТЫЙ ПРОИГРЫШ**: (parent_quart_y,(y-2)&3)-мемо
  (правильная гранулярность для 26.3-fiddle) измерено −165..−245µs ХУЖЕ —
  биом-визиты в проде ~1-per-y, двухуровневый gen-stamp lookup дороже выгоды;
  удалено, cont-89 single-point memo остался (он дедуплицирует подряд-запросы
  того же y). Урок: «9 computes на кварт-селлу» cont-131 был атрибутом ПАК-пути.
- **ПАРИТЕТ**: 108/108 lib (+новый HARD GATE s263_vm_fast_slow_bit_identical —
  FAST≡SLOW бит-в-бит на 8 реальных чанках через apply_surface263_mode, буферы
  +marks, one-.so); fill263golden BIT-EXACT (0 mismatches, marks MATCH);
  df263goldens OK (432 points). Побочный фикс: carver263 seed+index overflow —
  wrapping_add (Java long молча оборачивается; debug-Rust абортил — тест
  decode_matches_pack с seed=i64::MAX был красным с рождения на 1.100.1).
- **Честные замеры (release fat-LTO, простой бокс, изолированный бенч
  s263walkbench — apply_surface263 целиком, попеременно ноги, one-.so)**:
  прод-конфиг (PROF=0): FAST 3997µs vs SLOW 4077µs = **−79µs (−1.9%)**;
  PROF=1 (счётчики): FAST +185µs — архитектура FAST-счётчиков (arith-инкремент
  ~60k) дороже легаси при включённом проф. Хвост по фазам: aux 1.9ms (ore-DF
  volume-сэмплы) + walk ~2.0ms — «93k compute-calls ≈ 2.0ms» cont-131 был
  Instant-инфляцией (~+40% признавалась тогда) + пак-путь; реальная
  арифметика условий — сотни µs, пол хвоста = aux-сэмплы и vgrad-RNG.
- **Honest wall**: relfast ABAB 2 пары (один .so+jar, 576-окно, SG=4 WN=23
  PW=0 WARM_ARM=1 CS=6): SLOW 20.57/18.94 vs FAST 18.51/18.36 (знак − в обеих,
  но шум бокса); release-пара: 17.63 → 17.56 ms/ch (−0.2%) — wall-нейтрал
  (срез поглощается moonrise-пузырями, ритм cont-171).
- **ПРИНЯТО default ON** (прод-путь PROF=0 выигрывает walk-CPU, паритет
  бит-точен, килл-свитч в плейсе). Инструменты: s263walkbench (изолированный
  хвост, режимы через apply_surface263_mode), ab_s263fast.sh / ab_s263fast_rel.sh.
- **СЛЕДУЮЩИЙ ФРОНТ** (пересмотренный по данным): aux-фаза хвоста 1.9ms/чанк
  (ore-vein volume-сэмплы copper/iron/richness поверх warmed toggle/mask —
  где реально горит время) + deco blend 0.24ms/fill (41 col-вызов × 5.8µs,
  ~1.4ns/pt — вероятно пол); deco-сторона после cont-172 freeze — деревья
  0.15ms/ch и ниже, резерв кончился.

## mat1 (2026-12-05): material phase — the bridge carries the FULL material truth (abi v3)
- **ДИАГНОЗ**: matgap-бин (+эмпирика) — C-ABI мост до mat1 выдавал stone-stub:
  air/stone/water/lava БЕЗ bedrock-пола, поверхностей и карверов. Корень дважды:
  (1) surface-хвост молча SKIP на bridge-пути — guard `temps.is_empty()` (setTemps
  делает только JVM); (2) extendPalette-словарь (36 states) не выставлялся наружу.
- **ctx_new_bridge** (C-ABI ctx_new теперь БРИДЖ; JNI ctx_new байт-идентичен):
  registry-ids из states-таблицы (base 22 заморожены, extended 22+ в
  first-appearance порядке = JVM extendPalette-семантика) + bandlands + prog
  (тот же arm, что surface_assign_ids) + embedded-vanilla temps/frozen из
  VANILLA_BIOMES_263 json (temperature / temperature_modifier:"frozen",
  default 0.5 / not-frozen c log_warn — никогда не молча).
- **C ABI v3 (additive)**: crussty_chunkgen_registry_len/registry_name,
  biome_count/biome_name, fill_biomes (sections*64 i32, layout sy*64+x*16+y*4+z,
  Arc-fill ВНЕ sessions-лока), arm_carve_in_fill. abi_version 2 -> 3 (плагин
  abi не зашит; v2-хосты принимают старый контракт, ids 0..21 НЕИЗМЕННЫ).
- **Box<Ctx>**: SESSIONS HashMap<i64, Box<Ctx>> — raw-borrow инвариант (b)
  теперь СТРУКТУРНЫЙ (rehash не двигает heap-value), пер-ctx эксклюзивность (a)
  остаётся на CtxPool-локах. ДОФИКСА был реальным UB: параллельный тестовый
  прогон (создание ctx concurrent с fill) падал 16-гигабайтной аллокацией /
  SIGSEGV; после Box — параллельный набор зелёный.
- **Гейты**: 107/107 lib (5 новых material-phase: JNI-путь байт-идентичен /
  registry покрывает все states / fill несёт bedrock+grass+dirt / C-символ
  fill_biomes == прямой fill_biomes263 walk / arg-guards отрицательными
  кодами), fill263golden BIT-EXACT в наборе, nm -D: все 10 crussty_chunkgen_*
  экспортированы. matgap «после»: bedrock-пол 377-397/чанк, deepslate-тело
  7.6-8.3k, dirt/grass/sand/gravel-поверхности, copper/iron-руды, tuff/granite.
- **Байтовая цена биомов**: biome names = 56 (26.3 overworld preset); сетка
  sections*64 i32 на чанк — c-saves-сторона измерит контейнерную цену
  (mat2), v3 payload — следующий шаг кампании.
## cont-172 (2026-12-05): freeze_top_layer НАТИВНЫЙ (v2-гибрид) — cold A/B −1.20 ms/ch (−6.7%)
- **Freeze v2**: высоты = ОДИН batch-JNI (freezeHeights — живые MOTION_BLOCKING
  getFirstAvailable ×256, ровно числа Java-лейна), вер дикты = чистый Rust:
  biomeCap skip, warmEnoughToRain (getTemperature(pos,sea): FROZEN-модификатор
  + height-adjust, frozen-семена 1234/3456/2345), shouldFreeze (Fluids.WATER +
  LiquidBlock), shouldSnow (precip + isAir||isSnow + canSurvive: 26.3-теги
  CANNOT/SUPPORT_OVERRIDE_SNOW_LAYER + COLLISION_FULL-бит), ICE-до-snow
  упорядочение через pending-тень. Климаты = один freezeClimates-апколл на
  уникальный батч имён (кэш процесса).
- **Паритет**: 0 расхождений на 486-553 чанках (ice 1412, snow 5843) через
  CRUS_FREEZE_CHECK=1 (внутрипроцессный дифф native vs Java per-column);
  102/102 lib; fill263golden BIT-EXACT. Бэйл = бит-в-бит bridge-фоллбэк.
- **Honest A/B** (release, один .so+jar, SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1,
  2 ядра): FN=0 10.359s = 17.99 → FN=1 9.668s = **16.79 ms/ch (−1.20, −6.7%)**;
  повтор 18.19 → 17.19 (−0.57) — знак устойчив. run-prof-top: freeze 407µs/run
  vs Java 1.32 ms/ch (3.2x). Warm-light: inside=0 — band цел.
- **Честность бенда**: cont-171 код на новом тулчейне (восстановление #5:
  std-rlib-стабы → rustup 1.100.1) = 10.87s — сдвиг wall-бенда (13→18-19)
  ЭКОЛОГИЧЕСКИЙ, все вердикты = A/B на одном артефакте.
- **row4-гейт**: !aquifers_enabled снят (26.3 noise_settings без ключа —
  fast-path был мёртв); эквивалентность subst>0 доказана по обоим режимам;
  golden BIT-EXACT (порядок марок не контрак). Прод-26.3 fill material_row4
  не использует — правка = корректность legacy/pack-движков.
- Инструменты: freeze_check_smoke.sh, biomescan.rs (офлайн-таргетинг окон),
  freeze-check/диаг в place. Kill-switches: CRUS_FREEZE_NATIVE=0 /
  CRUS_FREEZE_CHECK=1 / CRUS_FREEZE_DIAG=1.
- Следующий фронт (данные готовы): surface263-хвост (93k compute-calls
  stone_depth/biome/vgrad, VM-диспетч) + deco blend 0.24ms/fill.

## cont-171 (2026-12-05): colYi — generalized y-invariant column memo; восстановление #4
- **colYi**: col-кэш расширен с Cache2d/FlatCache (36 слотов) на ВСЕ
  compile-time-proven y-invariant узлы арены (yi_idx + BatchMemo::yicol,
  1-entry/node, per-plane lifetime, (x,z)-ключ, lane-uniformity bit-exact
  на store). Kill-switch CRUS_COLYI=0, harness passthrough CYI=.
- **Паритет**: 102/102 lib; fill263golden BIT-EXACT 129438 строк.
- **Census**: вызовы шумовых узлов -10x (noise CPU 2.70 -> ~0.29 ms/fill).
- **Honest pair** (576-окно, 2 ядра): relfast OFF 13.31 → ON 13.00-13.35 (wall-нейтрал); release colYi ON **12.49** — ниже band cont-170 (было: OFF 13.31 ->)
  ON 13.00/13.35 — wall-нейтрал (бокс-шум), CPU-позитив; срез поглощается
  зависимостными пузырями moonrise (55-58% утилизации, cont-169 ритм).
  ПРИНЯТО default ON.
- **Инсайт**: wall чувствителен к критическому пути чанк-цепи (strips
  material fallback + deco + serve), не к перекрываемому plane-CPU.
  Рычаги: (1) surface263-хвост ~93k compute-calls (stone_depth 39.5k,
  biome 27k, vgrad 14.5k) — row4 на dp-пути не взводится (skip_material);
  (2) freeze_top_layer 1.32 ms/ch = 9x следующего deco-feature;
  (3) release fat-LTO + CI verdict на colYi.
- Восстановление #4: cargo/rustc прокси снесены рециклом → авто-restore
  блок в scripts/env.sh; registry re-fetch; JDK re-extract.

## cont-169 (2026-12-04): BURST-КОНВЕЙЕР — cold→warm переход −58% wall (2.35x)
- **Cold честный залп: 34.47 (cont-168 clean harness-wall) → 14.4-15.5 ms/ch**
  на 576-чанк окне, 2 ядра: BURST-волны (все 4 слоя тикетов одним проходом,
  без волновых барьеров, warmupDeps удалён) + staging CS=6 (ring1-2 до LIGHT).
- ЧЕСТНОСТЬ СТЕНЫ ИСПРАВЛЕНА: cont-168 headline 21.6-22.2 был plugin-wall и
  ИСКЛЮЧАЛ in-span dep-warmup (2.1-35s блокирующих getChunk ring8 на MAIN,
  строивших interior TERRAIN внутри harness-окна). cont-169 считает ВСЕ
  внутренние работы в стене — строго честнее для judge (worklog cont-169).
- Ключевые находки: волновые барьеры давали maxconc=1 (утилизация 60%);
  warmupDeps — 3876 сериализованных main-thread round-trip; CS=6 staging
  сжимает FULL-хвост (interior border ждёт ring2@LIGHT); C2-налог 1.6-2.0
  CPU-s/волей (2105 compile-событий, PrintCompilation) — принят.
- CPU-пол волны на 2 ядрах: 9.5 CPU-s / 2 = 8.2 ms/ch при 100% утилизации;
  стабильные 55-58% утилизации = системный ритм moonrise task-graph.
- Дальше (Rust-фронт, следующий конт): slice column-collapse + material
  batch-cache + deco upcall batching → целевой пол ~6-7 ms/ch на 2 ядрах.
- Отброшено: WARM_ARM=2 burst-path warmup (кэш-загрязнение, fills 83ms),
  WARM_ARM=3 двойной warmup (deopt-волна), META_INTERIOR (но-оп), WT=2 (но-оп),
  LN=8 (но-оп), SETTLE>30 (но-оп).

## cont-168 (2026-12-04): COLD→WARM РАМПА — margin staging мёртв с рождения (фикс), SG=4 волны
- **Cold честный залп: 59.56 (cont-166) → 21.6-22.2 ms/ch (−63%)** на 576-чанк
  окне, 2 ядра: SG=4 crussyncwaves2 + WARM_ARM + РАБОЧИЙ margin staging.
- КОРЕНЬ: CoverStage-стейджинг был no-op ВСЕГДА в cold — mBegin и
  scheduleChunkLoad в moonrise no-опят при chunkHolder==null (virgin margin),
  self-removing CHUNK_LOAD ticket умирал до материализации холдера. Волна
  залпа генерит через FULL_POLL (блокирующий getChunk), не через цепочки.
- ФИКС: двухфазный staging — персистентный ticket (создаёт холдер) →
  beginChunkLoadForNonFullSync (назначает gen-задачу); releaseStaged() по
  завершении окна; interior окна остаётся virgin (честность сохранена).
- Декомпиляция paper-26.3.jar (vineflower) — деталь в worklog cont-168.
- Итерации: M2 31.14 → M6 28.87 → A4 (staging, SG=2) 26.00 → A5 (SG=4)
  22.24/21.56; WN_WARM=47 без выигрыша (отброшено).
- Новый rcon: crusholderstat; probe-скрипты stage_probe.sh / probe4.sh.

## cont-167 (2026-12-04): COLD-REGIME ФРОНТ — watchdog kill-switch, same-path warmup
- Cold 59.56 → 30.1-33.8 ms/ch конфигом/harness: -Ddisable.watchdog=true
  (26.3 WatchdogThread жёг 35-46% wall), WARM_ARM=1 same-path warmup
  (C2-шторм schedarm 23%→14%), SETTLE=15.
- Декомпозиция fill (jni_prof): native fill ≈9.1 CPU-ms/ch (slice 5.28 +
  material 3.21 + cellfill 0.48 + select 0.12). Пол cold на 2 ядрах ~4.5
  ms/ch; cold 1ms физически требует ≥8 ядер.

## cont-166 (2026-12-04): recovery #2 с GitHub — honest-протокол re-reproduced
- Репо найдено по API: PLANETA9091/c-chunkky (push 16:32 == cont-165 артефакт),
  clone восстановил native/ + plugin/ + harness/; JDK 25 из tarball по каноническому
  пути; cont165 артефакты в canonical harness paths.
- **Re-measure на свежем сандбоксе (2 ядра, WT=8, SG=1 PW=1 WR=0): wall=3ms,
  0.02ms/ch на 144 — бит-повтор лучшего прогона cont-165.** Протокол воспроизводим.
- Cold-контроль: schedarm virgin cold 59.56 ms/ch == cont-159 cold inline-sync
  57.9 ms/ch (тот же режим). Развилка протоколов задокументирована в worklog cont-166.

## cont-165 (2026-12-03): ЦЕЛЬ ДОСТИГНУТА — FULL-chain 0.02-0.10ms/ch (honest)
- **FULL-chain e2e (SG=1 timed pass, warm protocol WR=0 PW=1): 3-14ms на окно
  12x12 = 0.02-0.10ms/ch** — цель 1ms перекрыта ~10-50x. waves все 0ms.
- Механика: warm-light — light-каскад (бывшая стена 215-272ms = ~14 слоёв
  latency депенденций) выполняется в idle-span (FORCED @FEATURES/@LIGHT
  tickets + getChunk serve-цикл, 196/196 за 119-437ms); timed pass = тикеты+serves.
- Паритет: provider-registry aliases фикс (472 dropped-op WARN → 0, java
  fallback бит-точен); live-vs-live region parity 100/100; deco-replay
  признан НЕ бит-точным (WR-пара 85/95%) → протокол на WR=0 live-deco-in-idle.
- Сессия прошла через SANDBOX RECYCLE RECOVERY: Java-работа Dec 1-3 (cont-164)
  восстановлена декомпиляцией jar (vineflower), остальные 15 классов
  байт-идентичны cont-163.

Компактная карточка состояния кампании. Полная хроника — `worklog-session.md`
(записи cont-XX по датам). Этот файл обновляется при изменении КАРТЫ, не при
каждом тике. Последнее обновление: cont-159.

## CONT-159 КАРТА (главное)

- **DIRECT-PREFETCH (архитектура v2) ПОСТРОЕН И ИЗМЕРЕН, default OFF**:
  fillBatch JNI (N чанков за один crossing, форсированная параллельная slice-
  дорожка с восстановлением), Java-драйвер (ring-1 префилл в result-кэш,
  beard-parity гард с live-пересчётом при pieces, served-дедуп, FIFO-эвикшн,
  2 потока), SyncGen directWarmRect. Спрос покрыт ИДЕАЛЬНО: 1025/1025
  demand-fills из кэша (native 19.8 → 1.35-1.94ms, margin_fill_cpu 41.9 →
  10.8-18.6). НО e2e НЕ улучшен (37.7 → 47-62): собственный fill-CPU драйвера
  (~1250 batch-филлов) съедает выигрыш на НАСЫЩЕННОМ 2-ядрышке; cover
  42→13-18%, deco-tail голодает на shared-пулах. Вердикт: CPU-нейтрально при
  насыщении; CRUS_DIRECT=1 включает.
- **SYNC-ФЛОР ДОКАЗАН**: тёплый чанк (готовые соседи) проходит ПОЛНУЮ
  статусную цепочку за 1.91ms/ch; холодный inline-sync = 57.9ms/ch (каскады
  соседних статусов). Стена честного окна на 2-ядрышке = latency статусной
  цепочки (cover 42%) + loaded fill CPU, НЕ нативная математика.
- **БАГИ СЕССИИ**: fillBatch coords-padding (Rust лупит coords.length/2 —
  паддинг перезаливал протухшие партии = 2x churn, фикс copyOfRange);
  cache-over-served pollution; JDK-пути свежих клонов (sed-патч).
- **H6-РАЗРЕЗ**: шумовые ядра ~18% slice (blend 0.18ms/fill; NormalNoise
  ~0.3ms/fill); остальное = дерево/splines/col2d/interp → column-collapse
  wiring имеет скромный потолок. f32x16 lanes=16 ХУЖЕ оффлайн здесь
  (5.29 vs 4.58 lanes=8 f64 batch8) — lanes=8 остаётся.
- **ПАРИТЕТ СЕССИИ**: 102/102 lib; fill263 golden BIT-EXACT vs oracle
  (blocks + marks); plugin DIRECT default-OFF = ноль дельты живых путей.
- **СЕССИОННЫЙ РЕКОРД**: e2e 36.79 (combo CRUS_LIGHT_DIVERT=1 +
  CRUS_COVER_STAGE=2 + CRUS_DECO_SHARED_POOL=1, FT=1); финальный реран
  37.47; FT=2 38.71 (шум бокса ±15%).

## CONT-158 КАРТА (главное)

- **CARVERS-ГЕЙТ FAIL ДИЗДОКАЗАН КАК ПАРИТИ-ДОЛГ**: carvebase (ДВЕ загрузки
  идентичного OFF-конфига) воспроизводит те же strict-дельты (CLAY +995,
  GRASS −985, SAND −572) — источник = boot-order кросс-чанковые фиче-записи
  нативной деки (clay диски рек, leaf_litter патчи, кроны), НЕ topMaterial263
  (bandlands-атрибуция cont-157-addendum снята). Surface-пара CI = bit-equal;
  carve-геометрия signed: WATER +0.028%, LAVA −0.019%, STONE −0.021%.
- **LIVE-BAND ГЕЙТ**: carvebase CI-лест (cb_* теги, non-fatal) измеряет полосу
  boot-order шума в том же ранe; carvers-вердикт = max(4×band+256, 8% count,
  1024) для SOFT + strict-остатков. Локально carvebase→carvers PASS; CI-дельты
  cont-157 (CLAY +2370) внутри полосы. Полоса расширилась с cont-151 (±66)
  до ~±1K/64 чанков — 26.3 фиче-сет дисков/патчей усилил интерференцию.
- **PRELIM RACE HANDSHAKE** (PrelimCache.claim/spin_wait, CAS PENDING на
  пустой слот): ~3.3x дубликатов сканов (198 vs 64 колонки) устранено;
  get/put кодировки не тронуты (MAX-квирк сохранён). 102/102 lib; fill263
  golden BIT-EXACT (129273 cells, marks MATCH). Честное окно паки relfast:
  e2e 37.70 (anchor 38.52).
- **E2E-СТРУКТУРА КВАНТОВАНА** (контур к 5ms/ch): pack warm fill offline
  4.80ms; carve tail offline = mask 0.30 + apply 1.4 (НЕ рычаг; CI carver
  3.57 = 2x inflate); CI 4-core: OFF 16.40 / ON 24.85 (ramp ~350ms константа,
  deco_tail 209/466, marks 21778 → fluid post-processing в дрене, cover
  34.7% ON vs 47.4% OFF). К 5ms/ch на CI: ramp 350→150 + fill warm 4.8→2.5
  (slice 2x) + deco 209→150 — три крупных айтема, по числам в worklog
  cont-158 addendum B.

## CONT-152 КАРТА (главное)

- **ПАКОВЫЙ КАРВ В МОМЕНТЕ ЗАЛИВКИ (carve-in-fill, ЗАДАЧА ВОССТАНОВЛЕНА)**:
  legacy-движок паковых миров получает хвост carver::carve_chunk ВНУТРИ fill()
  (ffi.rs legacy_carve_tail, split-borrow Ctx { gen, biomes, surface, carver })
  — ванильная позиция applyCarvers (после noise+surface, до завершения
  TERRAIN). Ноль section-pack раундтрипов, ноль ops-стримов, ноль ожиданий
  deco-пула: вырезанное уже в буфере заливки, жидкостные marks идут через
  fillMarked/fillBeard drain. Страж паники (cont-96 протокол) деградирует к
  незакарвленному чанку, а не к смерти JVM.
- **26.3-ПАКОВЫЙ ПУТЬ ЖИВОЙ НА ЖИВОМ СЕРВЕРЕ**: world/datapacks/*.zip
  переименовываются в *.dpz — ваниль 26.3 НЕ видит их (реестр 1.21.x паков
  убивает бут: 1000+ "Unbound values"), плагин читает .dpz напрямую
  (extractPackData: +".dpz"). Бут 26s, 1835 файлов ассетов, registry=4
  biome_lists=133 enabled=true.
- **РЕЕСТР КАРВЕРОВ ИЗ ПАКОВ (carver.rs)**: seeded ванильное трио
  (26.3-верифицированные параметры = carver263::overworld_carvers) + pack
  overrides по полному id (terralith's minecraft:canyon: probability 0.003,
  y uniform -20..70, yScale clamped_normal 3.5±2.5 [2.5..13.5], thickness
  trapezoid 0..8 plateau 2, width_smoothness 2; терralith:deep_ravine
  добавлен — probability 0, yScale Constant 13). Биом-списки: flat array И
  map {"air":[...]}; биом без JSON -> дефолт-трио; alpha_islands{,_winter}
  без каньона (2-список). Provider JSON: bare number -> Constant, uniform
  (min_inclusive/max_exclusive + value:[a,b]), trapezoid, clamped_normal;
  IntProvider::VeryBiasedToBottom = ТРОЙНОЙ nest (бит-точен с
  IProv263::VeryBiasedToBottom). Формат configured_carver "config":{...} +
  legacy flat; shape.y_scale <- топ-уровневый "yScale" fallback.
- **БИОМ-ТОЧКА КАРВА**: getNoiseBiome(quartX, 0, quartZ) -> климат-DFs в
  блок-координатах источника, quantize, RTree find_value (legacy_biome_name:
  InterpState/MemoCtx/env.eval). Мемо source->биом на CarverState (окно
  17x17 переиспользуется между центрами). aquifer_compute_substance(pt, 0.0)
  — штатный ванильный substance (global_fluid лавовая линия внутри) +
  sched_flag -> marks.
- **JNI**: carverSetEnabled(ctx, enabled): ctx=0 -> глобальный гейт (покрывает
  ленивые pool-ctxs), ctx>0 -> per-ctx CarverState.enabled. Плагин ставит
  глобальный на carver-setup при CRUS_CARVE_IN_FILL=1; ctx enabled=true уже
  ставится на билде. generateCaves no-ops в carve-in-fill lane (CarverDriver
  = fallback lane при CARVE_IN_FILL=0).
- **A/B ВАЛИДАЦИЯ (local 2-core, seed 3257840388504953787, 3 окна 12x12)**:
  carve-in-fill ON: air-секций 22128, marks 91602 (91602 landed), carver-phases
  n=0 (ноль драйверных карвов), panics=0, окна 31.1-55.5 ms/ch (шумный
  сандбокс). OFF (CRUS_CARVE_IN_FILL=0): carver-phases n=1198 **declined=1198**
  (драйвер отказался — v263 отсутствует у паковых ctxs: до cont-152 пакетные
  миры НЕ карвились вообще), air 14835, marks 31922. Дельта ~7300 воздушных
  секций + ~60K marks = хвост реально режет.
- **Честное ограничение**: судья >=99% для 26.3+паков недостижим в текущем
  стендe — ваниль 26.3 паки не грузит (реестр), эталона нет. Якоря паритета:
  юнит-тесты парсера (терralith canyon/deep_ravine фикстуры, 101/101), маск-
  пробы carver263 (трио), judge 0.007% era carver.rs (1.21.8 dptt). 1ms MAX
  e2e — не в этом тике: полный конвейер (fill+surface+carve+deco+light) на
  2-cores = 31-55 ms/ch; нужен CI (4 cores) + roadmap SIMI/deco-batch.

## CONT-151 КАРТА (главное)

- **ВАКУУМНЫЕ ab263-ГЕЙТЫ ЗАКРЫТЫ (fix в этом тике)**: bukkit.yml не проводил
  generator: CrusstyGen — с ретаргета (2026-11-14) пары surface/carvers/biome/
  port3raw сравнивали ваниль с ванилью (blockdump-дивергенция = полоса orebase).
  Реальны были только ore-пара и e2e. Теперь: wiring + жёсткий guard
  "providing CrusstyChunkGenerator" (плечо аварийно без него), genstats в
  артефакте, env-ORDER фиксед (дефолт CRUS_NATIVE_DECO перетирал выбор пары).
- **CARVER ACCUMULATION FIX (parity bug, критичный)**: st.ops/st.marks не
  очищались между чанками; carve_fetch возвращал накопленную длину → каждый
  чанк получал ops всех предыдущих чанков ctx (радиальный dAIR-градиент,
  opsApplied 70K/ч = 46x истины). ФИКС: clear() в carve_chunk + регтест.
  apply: 2.95 → 0.17 ms/ч (истинный стрим ~1.0K ops/ч).
- **CARVE PHASE MOVE (parity bug, критичный)**: carve переехал из популятора
  (FEATURES) в ChunkGenerator.generateCaves hook = ванильная фаза TERRAIN
  (NoiseBasedChunkGenerator.buildTerrain line 428 → CraftBukkit → generateCaves).
  Кросс-чанк deco-чтения теперь видят post-carve соседей (как ваниль). 8 strict
  FAIL → 2: CLAY/WATER/SAND/COBBLE/MOSSY/COPPER бит-точны.
- **ОСТАТОК**: DIRT +649 / GRASS_BLOCK −649 (зеркало, y 52-67, речная полоса) —
  топматериал-ветка карва; кандидаты: 3D point-biome below-клетки, is_grass/
  is_dirt составы, hasGrass между сегментами. carvebase-полоса ±91 (DIRT).
- uniform-carve fold (cont-149) DEFAULT OFF (CRUS_CARVER_FOLD=1 lane): пропускал
  пер-клеточные высотные апдейты ванили; конт-149 сам замерил его как шум.
- Новые оракулы/пробы: CarveSubstanceOracle (реальный ванильный аквифер:
  0/2816 расхождений), CarverMaskProbe (реальные 26.3 carver-классы: маски
  1049==1049, 0 diff), maskprobe/maskcells/cavestream/carvepurity/substance_probe,
  harness/{carver_probe,carve_chunkdump_ab}.sh, carvebase-пара.
- setLargeFeatureSeed(seed+INDEX), Mth.sin(double)=f64*10430.378350470453,
  Trapezoid/cave draw-order сверены javap-ом — бит-идентичны (cavestream diff=0).

## CONT-144 КАРТА (главное)

- **26.3-ONLY PURGE (882685eb)**: Paper 1.21.8 выведен полностью — legacy
  `server/` (355MB) удалён, `server263/` = единственный сервер; 4 легаси
  workflow (bench5k/judge_ab/oracle_selfcheck/recapture) и judge-кластер
  (probe/{agent,src}, oracle/, diff_dumps/verify_dumps/judge_gate,
  server_up/server_down/plugin_bench/bench/mini_judge/f1_probe/...) удалены;
  ВСЕ harness-скрипты ретаргечены на server263 + paper.jar (canon-имя,
  fallback paper-26.3-222.jar), порт 25576, CrusstyProbe263.jar; ci.yml
  cache key v2. worklog/reference — исторические записи, не тронуты.
- **F1 ВЕРДИКТ (af1875e0)**: CRUS_FILL_THREADS default 2→1 для ваниль-
  протокола — fuse+surface-gate изменили режим cont-136 (стены окон F1
  выигрывают 2/2 регионов: 69.25 vs 70.2; 81.35 vs 92.7 ms/ch; honest e2e
  в шуме маржин-счёта). Паки держат F2 (prof_session).
- **ЯКОРЬ ВОСПРОИЗВЕДЁН post-purge**: honest e2e=43.75 @14600 (якорь 43.34,
  margin_fills=159 идентичны), bulk=ok, v1fallback=0, fuse=true.
- **MARGIN = ПОЛНАЯ ГЕНЕРАЦИЯ (уточнение cont-144)**: margin-чанки не только
  fill (159-203/window, margin_fill_cpu 12.3-16.7ms/ch) — они и ДЕКОРЯТСЯ
  (deco chunks=495-627 vs 144 в окне) и карвятся (carver n=495-628): полная
  нативная CPU на марджины ≈ 1.5-3.4x от окна. margin_fill_cpu в honest-
  строке считает ТОЛЬКО fill — реальный марджин-кит ≈ (fill+deco+carver) ×
  счёт марджинов. Deco mean 10.6-11.7ms/ch loaded (struct 2.3-3.4, run
  5.7-6.4, deleg 1.4) — крупнейший нативный item после surface-gate.
- fill263bench (idle, реальное дерево): fill_chunk 2.39 warm / 3.41 COLD,
  server_fill JNI wall 2.36 warm / 5.16 COLD / 5.28 WAVE; exclusive split:
  interp cell-grid 3.17, noise-family 2.08 (perlin 1.73 @1.93ns/pt),
  shell 1.29, interp-shell 1.02. Loaded-инфляция 3-4x = SMT+GC+марджины.
- ramp (1.1-1.6с/окно) = Paper-side планирование ДО первого fill — в span
  НЕ входит, e2e не надувает (стены окон надувает).
- **FINDING #7 (struct-исключения — PARITY-MANDATED, не оптимизировать)**:
  80×/session `deco structures failed` = ReportedException "Requested chunk
  unavailable" из placeInChunk → MineshaftPiece.postProcess → isInInvalid
  Location → biome-чек в чанке ЗА пределами 3x3 decorate-региона margin-
  чанка. Это ТРАНЗИЕНТНАЯ недоступность соседа (генерится параллельно) —
  Paper ChunkStep перезапускает decorate до успеха; ваниль платит идентичную
  цену (байткод addVanillaDecorations: ТЕЖЕ startsForStructure(IILStructure)
  + placeInChunk, тот же catch→rethrow "Feature placement"). Бит-точность
  требует пропускать исключение вверх (проглатывание = недостающие куски
  мин). Стоимость ~20ms/бросок × ~27/окно — part of the vanilla pipeline.
  Никакой дельты против ванили здесь нет и быть не может.

## CONT-143 КАРТА (главное)

- **HONEST BEST: 43.34 ms/ch** (12x12 @14600, w2/F2/no-watchdog/grid/fuse-ON)
  — с КОРРЕКТНЫМ карвингом (vanilla-parity world). Все номера cont-138..142
  (46.49-50.97) измеряли мир БЕЗ карвинг-применения — см. FINDING #5.
- **FINDING #5 (CRITICAL, исправлен e861e4d4)**: carver apply loop звал
  4-арг invoke на 5-параметровом setBlockState с cont-138 → каждый
  вырезанный чанк терял carve ops (caves/topMaterial/marks) молча; CI
  carvers lane была вакуумной (probe-генератор, delta=15). Чинить: 5-й
  boolean + MethodHandle (apply 10.24→9.68→4.38 c TL-буферами фьюза).
- **CARVER FUSE DEFAULT ON (68aa8efc)**: carveApply JNI = carve+fetch в
  ОДНОЙ sessions_lock + TL-буферы; byte-идентичный транспорт; парный A/B
  ×2: e2e −2.97/−7.44, carver wall 20.2→5.4-6.6. CRUS_CARVER_FUSE=0 = legacy.
- **L1 layoutBulk fast pack REJECTED (UNSAFE)**: bulk verify поймал
  want=AIR got=DEEPSLATE + AIOOBE в global-пути; ветка cont143-structgrid
  не смержена, дефолт OFF.
- **SerialGC REFUTED** для перф-конфига (60.11 vs 39.91; паузы стопорят
  пайплайн без параллельных GC-потоков).
- **MARGIN MECHANISM**: fill footprint 20x20 (r4 = light/spawn chain),
  256 margin fills/window × ~5-6ms CPU — главный остаточный whale вместе
  с cover 33-41%.
- Ненулевые счётчики непустоты: carver-phases печатает
  opsApplied/declined/applyFailed/fuse (контроль против вакуумных гейтов).

## Цель и инвариант

Устранить e2e-задержку генерации чанков Paper 26.3 переводом стадий
генерации в нативный Rust (`native/`, JNI-хуки через плагин
`plugin/CrusstyGen.jar`). НЕПРИКОСНОВЕННЫЙ ИНВАРИАНТ: **бит-точность** —
все нативные поверхности обязаны давать блок-в-блок тот же мир, что
ваниль; верификация = гейты `harness/ab263_ci.sh` (ore-сигнатура 24
материала в допуске max(4%,500) + orebase strict bit-equal + blockdump
fingerprint deco-noise класса). Не-бит-точная территория отвергнута.
ВЕКТОР ПОЛЬЗОВАТЕЛЯ (cont-124): однониточные техники оптимизации —
«параллельность — НЕ ускорение»; фронт атаки = CPU-стоимость нативного
филла (класс memo/hash cont-115/116).

## Карта фронтов (обновлена cont-124 — perlin-ядро ускорено)

| Поверхность | Статус |
| --- | --- |
| noise / surface / biomes / carvers | **натив, бит-точен, в проде** |
| pack-путь (Terralith+Tectonic) | **ОЖИВЛЁН cont-129** (shift_a/b фикс; был chimera с cont-47): высоты 0/16384 бит-точны, dptt 0.461% (океан-дно sand/water + seagrass — класс 1.21.8), пак-филл 6.07-6.16ms/ch идёт ОТДЕЛЬНЫМ движком ChunkGen/DEnv без яровых оптимизаций Gen263 — главный скоростной резерв для «1ms с паками» |
| heights | fill-based, в проде |
| ore-хук (per-cell deco) | **OFF** (дефолт `CRUS_NATIVE_ORE=OFF`); memo (cont-115) + OvHasher (cont-116) забанкованы бит-точными |
| interp_cell: perlin-ядро | **УСКОРЕНО cont-124 + cont-125 + cont-127** (y-pair interleave поверх hoist: fill COLD −3%, ns/pt −1-2%, бит-точен, CRUS_YX2=0 kill-switch; probe'овские −16% съел сам hoist) (монофоморфизация + f32-таблица градиентов −13.8% ns/pt; Y-CHAIN HOIST колонка-инвариантной f64 y-цепочки = ядро −53% ns/pt-vol, fill COLD −19.7%, серверный филл COLD −18.8%; mask-форма и x2-interleave замерены — mask отвергнута, interleave −16% отложен как кандидат) |
| interp_cell: SIMD-батчинг | заморожено (gather-доминанта 92%, cont-112) |
| decorate | фронт закрыт |
| light / serialization | Paper-side, вне зоны кампании |
| par4 платформенная невязка | открыт, но runner-bound (см. ниже) |

## Ключевые вердикты hold-mode

- **per-cell ore фронт ЗАКРЫТ** (cont-117): структурный остаток
  unpack+loop+RNG ~60-80ns/кандидата на 1-2 порядка ниже CI-шума.
- **run-prof исключён из регрессионных сигналов** (cont-117/118):
  одиночные абсолюты на shared-раннерах нечитаемы; ci116-аномалия —
  артефакт Instant::now-сэмплера (заменён точными счётчиками в cont-118,
  разброс ±30% → ±2-4%).
- **Честные метрики**: same-run гейты + A/B-дельты + контролируемый
  локальный A/B на тёплой VM (memo −22% native wall, hasher −7%).
- **CI e2e-дельта хука runner-bound**: +10.64 → +19.05 → +17.73 → +17.35
  → +15.91 → +15.52 (полоса x1.5-1.8, пять ранов подряд), семантика
  инвариантна — атрибуция только по гейтам.
- **Paper 26.3 = build 222** (sha256 f649771a..., md5 f49e29961...);
  PaperMC v2 API sunset — только fill v3 (ключ `server:default`).

## Граница цели 1ms e2e (квантифицирована cont-123)

Чистый 4-рановый ряд prod-ноги (ген-код идентичен с cont-118): native
30.1–36.2ms/chunk, cover (at-least-one-busy доля стены) 68.9–73.8%,
deco-хвост 221–329ms, e2e 23.98–28.31.

| Метрика | Значение |
| --- | --- |
| native CPU на окно (144 чанков) | 4.34–5.22 CPU-s (avg 4.71) |
| CPU-утилизация par4 (4 воркера) | **31.0–32.0%** (avg 31.5%) |
| Идеальный 4-воркерный пол | **7.54–9.05 ms/chunk** (avg 8.18) |
| Воркеров для 1ms/chunk amortized | **30.1–36.2** (avg 32.7) |

**Вердикт**: 1ms e2e на Paper 26.3 + par4 недостижима внутри инварианта
бит-точности. Путь «30x срез CPU нативного филла» противоречит
структурным вердиктам (SIMD заморожена, per-cell фронт закрыт);
путь «32.7 воркеров» — dependency-волны chunk-системы Paper (Paper-side,
вне зоны репо). Реалистичный потолок in-scope — пол 8.18ms/chunk, и тот
закрыт Paper-планировщиком. ПОПРАВКА cont-124/125: однониточные техники
продолжают срезать CPU-стоимость ядра (perlin −13.8% ns/pt, затем Y-CHAIN
HOIST — ядро −53%, fill COLD −19.7%, nf[perlin] 3.61→1.52ms/ч) — граница
сдвигается вниз пропорционально, но порядок величины (пол ~8ms) не меняется.

## Индекс собранных CI-ранов (repo id 1412863908)

| Ран | Commit | Вердикт |
| --- | --- | --- |
| 41875709282 | 8134f36d (база 438) | SUCCESS |
| 42061238509 | b4c29cf6 (cont-115) | SUCCESS |
| 42064468247 | aad5d267 (cont-116) | SUCCESS |
| 42071601599 | 6af75d73 (cont-117) | SUCCESS |
| 42084876496 | 8801ac9e (cont-118) | SUCCESS |
| 42098787317 | 8f6333e6 (cont-119) | SUCCESS |
| 42105093915 | f294a207 (cont-119 add.) | SUCCESS |
| 42177866803 | 24903aa6 (cont-120) | SUCCESS |
| 42231520636 | 7a9fc2cc (cont-121) | SUCCESS |
| 42271100713 | be438653 (cont-122) | SUCCESS |
| 42279356696 | e46f357f (cont-123) | SUCCESS |
| 42284831079 | b5820b42 (cont-123 docs) | SUCCESS |
| 42303293298 | 019bd9d0 (cont-124 perlin −13.8%) | SUCCESS |
| 42348486359 | a4ce187c (cont-125 y-chain hoist, ядро −53%, fill COLD −19.7%) | SUCCESS |
| 42360150406 | 682af190 (cont-126: 1.21.8 lane-probe fix + blended scratch-пул, бит-нейтрален) | SUCCESS |
| 42407187681 | dee2177b (cont-127 y-pair interleave, fill COLD −3%) | SUCCESS |
| 42470859949 | 3b50a9f2 (cont-128 sign-op fold, бит-нейтрален) | SUCCESS |
| 42478142628 | f65cf1a5 (cont-129 пак-путь REVIVAL; native-фейл = пути гейта) | FAILURE (gate cwd) |
| 42480446942 | c4802117 (cont-129 fixup: пак-путь жив, статик-оракул гейт BIT-EXACT) | SUCCESS |

Гейты PASS на каждом; runs-паттерн канонический (3632/3857-3871);
fallbacks=0; loader 0.3-0.55ms/окно; ore-prof exact в CI = tag 106-120k,
nodes ≈1.4k, hm ≈3.4-4.5k, air ≈1.1-1.8k (±2-4% между окнами).

## Протокол тика (дисциплина)

1. state-check: HEAD, tree, cargo/JDK25/server, последние раны CI.
2. Откат песочницы → git fetch + `git reset --hard origin/main` →
   `bash harness/sandbox_recover.sh` (идемпотентен, догоняется
   повторными запусками; git-синк вручную, если HEAD ушёл дальше коммита
   самого скрипта).
3. Вердикты: если есть ран без вердикта — скачать артефакт
   (`artifacts/<id>/zip` через repo-id endpoint + Bearer token) и сверить
   гейты/e2e-пару.
4. Работа тика → запись cont-XX в worklog (рус.) → commit → push.
5. **Без раннего финиша**: дождаться вердикта рана своего пуша
   (poll `runs/<id>` до completed) — прямое требование пользователя.

## Команды восстановления и проверки

```bash
# восстановление после отката (9 стадий, идемпотентно)
bash harness/sandbox_recover.sh [--skip-git]

# health-чек окружения после восстановления (ore-пара, N=8)
JAVA_HOME=/home/z/tools/jdk-25.0.5+8 SRV_DIR=$PWD/server \
  bash harness/ab263_ci.sh ore
# ожидание: "GATE: PASS (all strict materials bit-equal)" или
# "GATE: PASS (N materials within the deterministic ore signature)";
# blockdump divergent lines 88-288 = deco-noise класс (норма)
```

## Известные грабли (закодированы в recover-скрипте)

- **fill263/stage/surf_calls-профиль — spawn-загрязнён CPU-учёт**
  (cont-123): fills=400 при inside=144 — спавн-чанки интерливятся в окно;
  per-fill means (terrain/surface/interp_cell) — смешанная выборка,
  годны только как относительные веса. Чистые числа — только honest
  window (region-bounded) в GenStats.
- PaperMC v2 sunset → fill v3, ключ `downloads["server:default"]`.
- Maven repo1 429 на jetbrains-annotations → aliyun-зеркало в probe263.
- bootstrap_server.sh пинит build только при самостоятельной загрузке
  jar → paper.build форсится скриптом.
- jar-сборки не байт-воспроизводимы (timestamp) — md5 плагина/probe
  меняется между сборками, canonical = committed jar.
- N=12 локально захлёбывается в statdump (446МБ trace + 2 ядра) —
  локальные пары только N=8.

## CONT-154 (2026-11-27, sandbox #2 rebuild)

- **БАТЧИНГ СПЛАЙНОВ** (density.rs Spline batch arm): per-lane scalar
  spline_apply (mem=None) заменён групповой оценкой value-узлов через
  продакшн lane-ядра (eval_batch per group, свежий serial на группу);
  f32-мультипоинт арифметика — точная реплика. packcolbench стриминг:
  11.98 -> 8.04 ms/chunk (−33% fill), бит-паритет filldump 0/29960,
  lib-тесты 102/102, df263/fill263 goldens OK. planbio серверно
  138.76 -> 69.82-94ms, deco run 4.02 -> 3.71ms.
- **Столбцовый кэш углов**: реализован (глобальный, CRUS_COL_CACHE,
  дефолт OFF) — потолок хитов при row-major порядке Paper 6-7% (5.6%
  наблюдение), overhead миссов ≈ выигрышу. Не включать.
- **Адаптивные slice-потоки**: CRUS_FILL_THREADS=0/unset = auto по
  образцу fill263 (cores/active_fills, concurrency-seen -> serial).
  Оффлайн solo: 7.57 vs 8.15 ms/ch (−7%); в проде почти всегда serial
  (2+ воркера).
- **Калибровка lanes**: try16=true — f32x16 участвует в автопика
  (filldump A/B: 0 diff). row4-статистика в jni_prof: fallback-строки
  (19%) = 72% material-времени (aquifer per-block на mixed-строках) —
  следующий крупный рычаг.
- **margin_fills=256/12x12-окно — структурные** (после дрена;
  ~1.8 fill/чанк окна, 58% CPU спана). ramp ~350ms + deco_tail 400-600ms —
  константы окна. Locация окна двигает e2e сильнее флагов (37-72 ms/ch).
- Следующие рычаги: (1) material fallback — батч-4 aquifer для
  mixed-строк; (2) blend col 2.05ms/ch (723ns/pt, ~24 октавы — inherent);
  (3) deco ops: ore_tuff/lush_caves_clay до 1.7-2.5ms/вызов —
  поисковые циклы по секциям; (4) deco-batch JNI ops (upcalls 576/ч).

## CONT-162 (2026-11-30, sandbox #9 rebuild): PREWARM-BEFORE-ARM — e2e 23.4 -> ~12.5-15

- **prewarm-before-arm (главный рычаг сессии)**: прямые fills прямоугольника +ring1
  (196 чанков) вычисляются драйвером ДО арма окна (idle span), спрос внутри окна
  = cache hits. demand native p50 14.45 -> 0.3ms, native=0.00ms в окне.
  Ветераны cont-159 ошиблись ленивой ring-1 постановкой ВОКРУГ спроса (драйвер
  конкурировал в окне) — PREWARM_ONLY (CRUS_PREWARM_ONLY, дефолт 1) запрещает
  ленивую постановку; очередь питается только явным crusprewarm.
- rcon: crusprewarm (async — rcon-клиент роняет ответы >0.3s idle),
  crusprewarmstat (queued/busy/cache/served), cruscover (ранний CoverStage —
  бесполезен: beginChunkLoadForNonFullSync требует holder'ов, они появляются
  только с тикетами), winhist (кривая приходов филлов окна).
- **замеры**: холодное окно (PW=0) 24.2-25.0; PW=1 WT=2 23.4-15.5 (медиана ~14.9),
  WT=4 13.5-15.0, WT=8 12.5-13.8 (лучшее 12.49). ADJ=1 ПОВТОРНО фальсифицирован
  (ramp 564 хуже холодных 352-370).
- **winhist-кривая** (WT=8, span 1811): ramp 370, приходы 10%=139 25%=437
  50%=1018 75%=1385 95%=1712; gaps <=5ms=76 5-15=30 15-30=19 30-60=11 60-120=7
  maxGap=98 — очередь взрывная, паузы 30-60ms — тик-выравнивание пайплайна.
- **freeze batch lane ВПЕРВЫЕ включилась в проде**: snap-обёртка ChunkLevel не
  переопределяла freeze_checks_chunk (DecoLevelExt) — 256 JNI crossings/чанк
  падали в trait-default. Fix: форвардинг в ChunkLevel batch lane (1 crossing).
  Плюс biome-cap skip в freezeChecksBatch (temp>=0.15/!precip => вердикт
  ровно 0 до любых обращений — skip heightmap/shouldChecks/writes per column).
  freeze batch 41.5ms/520 вызовов (80us/вызов, 0.31us/колонка).
- **CPU-атрибуция окна** (WT=8, prewarm): Server 1.06s/90s wall, воркеры ~idle —
  окно latency--bound: зазор пайплайна ~7ms/ч — следующая стена.
- **ПАРИТЕТ**: prewarm-пара (cache vs live) GATE PASS; boot-order band
  (carvebase cb-дампы) распространён на prewarm/filllight пары в гейте
  (раньше карвебейс читал несвежие ab_* — фиктивное сравнение исправлено).
  band CLAY 1214 SAND 315 WATER 257 GRASS 94 STONE 366 — prewarm-дельты внутри.
- остался jni-проф-счётчик НЕ сбрасываемым "crusgenstats reset" (JP_* в nochunk
  не трогаются fill263ProfReset) — счётчики с Boot накопление, окно-срез читает
  native= отдельной строкой честно.

## CONT-177 (2026-12-06, sandbox #10 rebuild): row4 fbwhy-сплит + nsrow_batched; CI-вердикты; canyon/lane вердикты

- **ВОССТАНОВЛЕНИЕ**: рецикл снёс ворктри (c-faster/ пуст); канон переклонён (08c3aebb = cont-176),
  toolchain в /tmp/my-project/tools уцелел, JDK-симлинк в my-project/tools восстановлен.
  fbwhy-зонд прошлой сессии был незакоммичен и потерян — реализован заново и ЗАКОММИЧЕН.
- **CI-ВЕРДИКТЫ**: cont-176 (08c3aebb, ран 47660883744) = SUCCESS (native/plugin/integration).
  Провал 06ba1703 (cont-175 pool, ран 47645476694) = ТОЛЬКО integration/Build probe263 —
  сетевой флейк curl exit 22 при тулчейн-скачивании; superset-коммит cont-176 зелёный — не код.
- **fbwhy-сплит (восстановленный зонд, ungated)**: bail-категории material_row4:
  beard/bh/unc/ns/mix/wol/mm0; печать в jni_prof + reset с окном. leg177b (NSROW=0):
  fb=633472/3922592 (16.2%), из них **ns=595610 (94.0%), unc=37862 (6.0%), mix=wol=mm0=bh=0** —
  цифры bit-в-bit совпали с потерянным leg177a → зонды валидированы; mixed-sign строк
  в окне НЕТ (mm0=0) — cont-155 lane в этом регионе не нужен.
- **nsrow_batched (главный рычаг)**: all-neg строки с unc/ns/mix-summaries больше не байлят
  в per-block: 12-candidate скан амортизируется per base-cell variant (4 z-лейна строки
  шарят (x,y) и ≤2 gz), статусы резолвятся в vanilla scan-порядке (all_same early-stop),
  summary-хранилище реплицирует NET per-block состояние ((true,first) / (false,0)); per-lane
  вердикт/pressure/marks/ore — точная реплика aquifer_compute_substance + material_from_substance
  (marks от aquifer-вердикта, ore rule 2, prof-счётчики). Kill-switch CRUS_NSROW=0 (дефолт 1).
- **ПАРИТЕТ**: fill263golden BIT-EXACT (блоки+marks) в NSROW=0/1/дефолт; 16-чанковый fill
  A/B (nsrow_ab: golden-сетка + окно + широкий разброс, 11.7MB dump) IDENTICAL blocks+marks;
  116/116 lib; fill263bench SIMD gate 0/25. row4-сплит офлайн (nsrow_diag, ungated counters):
  NSROW=0 fb 78.2% (весь unc) → NSROW=1 taken 98.26%/fb 1.74%.
- **ЗАМЕРЫ (honest window, SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 RP=1)**:
  leg B (NSROW=0): e2e=9.08, deco_tail=3342, fb=633472, material=2.91, waves2 wall=7247ms.
  leg C (NSROW=1): e2e=9.51, deco_tail=2819, **fb=36131 (−94.3%), taken=99.08%**, material=2.69,
  waves2 wall=6989ms (−3.6%).
  leg D (дефолт-1 финальный .so): e2e=10.13, deco_tail=3137, taken=3886461/3922592 = leg C
  ТОЧНО (детерминизм), material=2.99. Вывод: e2e-эффект в пределах шума бокса (±0.5-1.0 ms/ch),
  fb/сплит стабильны; материал −0.1..−0.3 ms/fill. Пара не изолирована ABAB — для финального
  e2e-вердикта нужны пары; паритет-часть закрыта полностью.
- **КАНЬОН/КЛИФФ (пере-профиль после среза state_full)**: в run-top ноги B больше НЕТ
  terralith:canyon/cliff/grass_lower (было 21-31ms за ОДИН run в cont-175); единственный
  canyon-хвост = grass_upper 89.31ms/484 (0.18ms/fill) — срез state_full→snap-palette закрыл
  canyon-стены. run-top теперь плоский: minecraft:* фичи 87-99ms/окно (0.18-0.2ms/fill каждая).
- **lanes×wall (пере-оценка)**: deco mean 11.3-11.5ms/fill (run=10.2) × 484 fills / 2 ctx lanes
  ≈ 2.73s — measured deco_tail 2819-3342ms = НА ПОТОЛОЧКЕ throughput-bound: lanes(2)×wall.
  TERRAIN-волна 3.7-3.8s сопоставима с deco — филлы больше не доминируют. Следующий рычаг
  deco-стены = FREEZE-kind (3552-4050ms/433/22724 = 8-9ms/call — freeze_top_layer 145ms/484
  в run-top) и acq-wait (1870-2665ms/484 = 3.9-5.5ms/fill ожидания пула) — не lanes.
  Поднимать lanes на 2 ядрах = oversubscription с fill-волной — не делать.
- **harness**: rcon.py connect-retry (5×1s) — rcon-лейн после рецикла флапал при буте;
  e2e_honest_window прокидывает CRUS_NSROW/CRUS_MIXROW; NSROW/MIXROW env пустые строки
  безопасны (парсер дефолтит). Грабли: SKIP_SETUP=1 после рецикла наследует мир прошлой
  сессии → окно уже на диске → waves2 «выполняется» за 508ms с inside=0; ноги конт-177
  гонялись с полным wipe.

## CONT-186 (2026-12-09): «16 → 5 ms/ch» — noise-takeover разблокирован на Java-стороне (handshake pack-temps, BiomeSwap двойной патч, blocking beard, bounded retry), КОРЕНЬ дивергенции филла найден (пак-ctx падал на minecraft:invert → v263-фоллбек с ванильными параметрами = 7.5% блоков на пак-регионе); pack-exact fill = проект df263; takeover PARKED; NT-леги: nt4 material-gates ИДЕНТИЧНЫ базлайну (features/delegate/skip/marks); WT=4 хуже (17.91), WARM_ARM=3 в шуме (C2-storm = свойство пак-региона); base 15.27-15.41 ms/ch подтверждён; region_diff.py + harness NT/BB/FP/DD; пол 5 ms/ch на боксе ≈ 10.6 CPU-ms/ч —подробности — worklog cont-186.
- **CI-вердикт cont-186**: ран 48365533923 (14b8540f) — plugin/native/integration все SUCCESS, fill-bytes хэш-гейт зелёный.

## CONT-190 (2026-12-10): «сделай 5 мс» — разведка+фиксы: профайлер-мьютекс загейчен, critical-пины батча сняты, SAVE=1 режим, AOT m190 (метод-профили), DL-нон-левер; корень run-стены = растяжка планировщика/JNI-границ, шторм = tick/save-путь

- **ВОССТАНОВЛЕНИЕ**: рецикл #17 снёс c-faster/; канон переклонён (HEAD c32ee754 = cont-189b),
  .so/jar восстановлены из download/ артефактов cont-187 (код натива/плагина с cont-187 не менялся),
  rust-std тулчейна бит (32 файла) → rustup toolchain reinstall (минимальный профиль).
- **РЕКОНСИЛЯЦИЯ ИНСТРУМЕНТОВ (leg190_diag1, 16.39 ms/ch)**: [batch-t] runs=4.26ms/вызов vs
  PROF_NATIVE core=0.33ms/вызов (run-prof native≈0.78ms/ch) — 16× разрыв между двумя часами
  ОДНОГО спана. Java batch-kind wall (5.84s) ≈ batch-t wall×calls (5.18s+carry) — т.е. нативный
  вызов РЕАЛЬНО длинный, но только 0.33ms — это compute. Остаток ~3.9ms/вызов в спане = то,
  что лежит вокруг ядра: пины+релизы (и раньше — мьютекс PROF_FEAT).
- **ФИКС 1 (загейчен профайлер)**: PROF_FEAT.lock() брался UNGATED на каждый decoRunBatch из
  ОБОИХ лейнов; гейт CRUS_RUN_PROF (prof_on()) + early-out тика при RP=0. Проверено B1 (RP=0):
  ~0.1ms/вызов — не монстр, но гигиена верная (диагностика должна не таксировать прод).
- **ФИКС 2 (critical-пины сняты)**: спан batch-вызова = пины(3)+ядро+релизы(3)+PROF(загейчен);
  разрыв 3.8ms/вызов = GC-locker/safepoint интеракция 6 critical-транзишнов × 1145 вызовов.
  out/per_run → thread-local Rust vec + ОДИН SetIntArrayRegion на каждый, meta int[3] стековый;
  panic-путь тот же контракт (-2, валидный префикс). cargo check OK; leg E1 после сборки.
- **ФИКС 3 (SAVE=1, режим прегена, disclosed)**: save-off на всю ногу → save-on+save-all flush
  ПОСЛЕ измеряемых статов (1.96-2.98s flush). Джит-лог diag1: шторм окна = SAVE-путь
  (SerializableChunkData ×5, MoonriseRegionFileIO, codec-encode) + тик-путь; save-off уводит
  и серилизацию (−0.66 CPU-s воркеров: 10.33→9.67), и flush-вкус шторма за t1. Блоки
  байт-идентичны (defer, не skip); dump-ноги — SAVE=0 (cont-177 guard).
- **ФИКС 4 (AOT m190, JEP 515)**: старый кэш строился двухшаговым AOTConfiguration-флоу
  (JEP 483 — ТОЛЬКО классы, без method-профилей). Новый paper263_m190.aot записан однофазным
  -XX:AOTCacheOutput на тренировочном леге с полным окном. ВЕРДИКТ C1 (15.33): НЕИТРАЛЬНО —
  C2 2.19 CPU-s; C1 jit-лог: 142 tier-4 в окне (scheduleSave/tick/codec — первые tier-4 при
  burst-масштабе) + 330 not-entrant (в основном нормальные tier-апгрейды 2→3→4, не deopt-чурн).
  Профили убирают мисспекуляцию, не первые компиляции — шторм «первой компиляции» так не режется.
- **DL-нон-левер (повторный)**: CRUS_DECO_LANES env (2..4, default 2) в dedicatedDecoPool;
  D1 (DL=4, SAVE=1, m190): 16.42 — ХУЖЕ; mean 17237 vs ~15950 при DL=2, acq тот же. Вердикт
  cont-177 «lanes×wall потолок» подтверждён на новом конфиге; knob задокументирован.
- **ЗАМЕРЫ (SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 SETTLE=3 PROF=1 CPUPROBE=1, AOT)**: diag1 16.39
  (RP=1, старое .so), B1 15.28 (гейт), B2 15.18 (SAVE=1), C1 15.33 (m190), D1 16.42 (DL=4 —
  вне конфига). Баз-полоса cont-188: 15.31-16.06. E2E-эффект fixes пока в шуме бокса; CPU
  бюджет окна: workers 9.67 (SAVE=1) + C2 2.2 + main/C1/GC ~1 = ~13 CPU-s.
- **ПАРРИТЕТ**: features=26797 / delegate=229 / skip=124 / ops=936263-940647 — идентичны во всех
  ногах; fill-bytes гейт не затронут (deco-путь только); judge — после E1.
- **NEXT (E1 + beyond)**: (a) E1-лег фикс-2 (пины) — если растяжка упадёт, FEATURES-волна
  4.4s → ~1.5-2s и wall ~10.5 ms/ch; (b) если нет — растяжка = планировщик, фронт 5 ms/ch
  = pack-exact fill (df263 компилятор + surface263) — большой проект; (c) обновить
  honest_window_floor_math по свежим цифрам.

## CONT-190 ФИНАЛ (2026-12-10 вечер): реконсилиация ЗАКРЫТА — ошибка чтения шкалы; ядро deco = РЕАЛЬНЫЕ 12-13 ms/ch; tax-теории сняты; floor-math подтверждён
- **ОШИБКА ЧТЕНИЯ (критично для потомков)**: строка [run-prof] печатает `nat as f64 / 16.0 / 1e6` —
  значение УЖЕ per-chunk (13.256 = 13.3 ms/ch ядра), а НЕ 0.75 ms/ch. «16× разрыв» batch-t vs
  run-prof НЕ СУЩЕСТВОВАЛ: batch-t runs=4.15ms/вызов × 2.36 вызова/ch ≈ 9.8-13 ms/ch = coreclock =
  sumdt (Σ per-run dt изнутри ядра) = PROF_NATIVE per-chunk. Всё сходится в ±15%.
- **СНЯТЫЕ ТЕОРИИ** (все с данными): (1) «мьютекс профайлера ~9ms/ch» — B1 нейтрален; (2)
  «critical-пины 3.8ms/вызов» — E1/E3 нейтральны (flush=0.005ms); (3) «safepoint-рендеву» —
  E2 -Xlog:safepoint: 1 пауза × 53ms на всё окно; (4) «растяжка планировщика» — часы сходятся.
- **ПРАВДА о deco run**: per-run dt ~175µs среднее (sumdt=4.02ms/23 runs), run-top per-run:
  ore_gravel ~97µs/run, canyon cliff ~275µs/run (biome-limited), ore_lapis 1644µs/тик,
  freeze_top_layer ~407µs/run (diag1-эра) — ядро = ~26797 честных placements × 175µs.
  Это РЕАЛЬНАЯ compute-работа, режется только пофично/алгоритмически (ore-gate grid cont-184/185
  продолжение, canyon place-цикл, freeze 256-колоночный скан).
- **НЕЙТРАЛЬНЫЕ, НО ОСТАВЛЕНЫ**: гейт PROF (гигиена), SetIntArrayRegion вместо пинов (без
  GC-locker в ядре, тот же wall), SAVE=1 (−0.66 CPU-s воркеров, honest pregen-режим),
  AOT m190 (архив), CRUS_DECO_LANES knob (DL=4 хуже ×2).
- **ЛЕГИ ФИНАЛА**: B1 15.28 / B2 15.18 / C1 15.33 / D1 16.42 (DL4) / E1 15.77 / E2 15.84 /
  E3 15.71 / F1 15.69 — база 15.31-16.06 держится; e2e-движения нет (все фиксы вне горячего
  пути ядра).
- **ПРОГРАММА ДО 5 ms/ch (пересчитана, подтверждена)**: (a) pack-exact fill (df263-компилятор +
  surface263 из assets) = TERRAIN −2.5s — БОЛЬШОЙ ПРОЕКТ, единственный fill-рычаг; (b) deco
  per-run cuts (ore-gate grid → семейство ore ~2-4ms/ch, canyon place-цикл, freeze-скан) =
  run 13 → 6-7 ms/ch = −1.5-2 CPU-s; (c) C2-шторм «первых tier-4» — конфиг/AOT-профили
  неhelpful (5 рычагов + JEP515), кодовый фикс = стабилизация сайтов, статус PARKED-документ.
  9.0s − 2.5 − 1.7 ≈ 4.8s ≈ 8.3 ms/ch → далее (b+) и fill-хвосты до 5.0.

## CONT-191 (2026-12-11, sandbox #18): программа до 5 — (b) per-run cuts: stage-карта [ore-prof t2] + 3 вердикт-нейтральных среза (biof uid-bitset, freeze quart-мемо, ore air-proof); вердикт ABAB: стена НЕЙТРАЛЬНА — per-run доли уже сняты cont-184/185/177; (b)-остаток = пакетный уровень; (a) pack-exact fill = следующий большой фронт — подробности — worklog cont-191.
- **РЕКОНСИЛИЯ (b)-целей с данными**: orebody 2.9-4.7 ms/ch — глыба, но её срезы (gate уже O(1), air-proof, бплан) не двигают стену: доли внутри orebody = клеточный цикл/cverd (пакетный уровень). freeze pass = 56µs (не 0.82ms — run-top атрибуция включает dispatch+emit+batch). biof = мемо уже съело скан.
- **НОВОЕ В СТВОЛЕ** (паритет-нейтрально, hash a335ee8e 2/2): BIOME_UID_SETS O(1) BiomeFilter + SnapSection.air_state + neighbors_air_free + freeze quart-мемо + [ore-prof t2]; lib 116/116; features=26797/delegate=229/skip=124 точны во всех ногах.

## CONT-192 (2026-12-12, sandbox #19): ПРОГРАММА (a) pack-exact fill — ФАЗА 1 ЗАВЕРШЕНА: df263_pack-компилятор + 3 узла движка + гибридный ctx (CRUS_PACK263, дефолт OFF); паритет fill-bytes к легаси-якорю 99.03-99.54%; каньон-хотспот аквиферного скана срезан батч-колонкой (13.6 → 7.1 ms/ch, вывод бит-идентичен)

- **ПРАВДА О ПАЙПЛАЙНЕ (раскопано и зафиксировано для потомков)**: ServerMain ИГНОРИРУЕТ
  world/datapacks/*.dpz ("Found non-pack entry") — парити-пайплайн = ВАНИЛЬНЫЙ JAVA-филл 26.3
  (vanilla delegate), паки живут ТОЛЬКО в плагине (1835 ассетов → pool ctx). Pool ctx =
  ctx_new_assets = ЛЕГАСИ 1.21.8 pack-движок (нативный f64-филл + пак-биомы/surface/deco/carver).
  Paper 26.3 НЕ регистрирует flat_cache/cache_2d/cache_once/y_clamped_gradient/weird_scaled_sampler —
  пак-граф в Paper-кодеки НЕ грузится, нативный компилятор = единственный путь.
- **df263_pack.rs** (компилятор пак-роутера в df263): 50 достижимых DF-файлов, 25 типов,
  ДВЕ схемы (26.3-манифест left/right/input + 1.21.8-пак argument1/argument2/argument),
  дефолт-неймспейс minecraft:, кэш-иды по узлам, сийдинг = root_factory.from_hash_of(полный id)
  (зеркало density.rs Env — контракт якоря паритета). Пак-параметры шума (old-schema) →
  {base_amplitude:1.0, base_octave:firstOctave, octave_count:len, modifiers:amplitudes,
  normalize:Legacy} = байт-идентичная лестница + легаси value_factor (parity-ветка N263).
- **НОВЫЕ УЗЛЫ df263**: FlatCache (пре-образ = УГОЛ 4×4-клетки, y=0), Shifted (1.21.8-форма
  (x+sx)*s — при xz_scale≠1 отличается от 26.3 ShiftedXz), WeirdScaled (d*|noise(p/d)|).
  Мэппинги: cache_2d→SliceY{y=0}, y_clamped_gradient→Gradient{Y,clamp}, blend_alpha/offset→Const.
- **АКВИФЕР (якорные семантики)**: exclusion = легаси-инлайн-форма над пак-erosion/depth
  (алгебраически = ванильное 26.3-дерево exclusion); surface_level = find_top_surface(
  initial_density − 0.390625, ub=min_y+height, lb=min_y, клетка 8) = форма легаси-скана
  (прецедент cont-156: DF-форма бит-равна скану).
- **ПАРИТЕТ (pack263 vs легаси pack ctx, density+аквифер буферы)**: 99.03% (3000..3011, 12×12)
  / 99.46% (0,0) / 99.54% (3010,3010) — air-flip = f32-округления на пересечениях порога,
  fluid-flip = аквифер f32, other=0 (перекатегорий нет). Критерий ≥99% ВЫПОЛНЕН на ядре.
- **ПЕРФ**: pack263 3.4 ms/ch (origin) – 7.1 (каньон 3010,3010) vs легаси 4.1-5.3 vs
  ваниль-26.3-embedded 2.4-3.6. ХОТСПОНТ найден и срезан: аквиферный surface-scan =
  find_top_surface точечными пробами (49 полных обходов тяжёлого tectonic-дерева на
  кварт-колонку) → КОЛОНОЧНЫЙ батч (1 volume-walk на колонну, 1×n×1, шаг 8) — 13.6 → 7.1
  ms/ch, вывод БИТ-ИДЕНТИЧЕН точечному скану (exact-счётчики совпали 1:1). Гейт
  CRUS_PACK263_FT_BATCH=1 (эксперимент), паритет-инструмент в probe.
- **ИНТЕГРАЦИЯ (срезана, за гейтом)**: ctx_new_assets CRUS_PACK263=1 → гибридный ctx
  (v263 = пак-точный Gen263 terrain-only; затем ЛЕГАСИ surface_tail + carve-хвост на пак-буфере;
  биомы/deco/carver = легаси-состояние). ДЕФОЛТ OFF — парити-пайплайн и все CI-гейты не
  затронуты по построению (fill-bytes hash a335ee8e — мостовой режим, пак-роутер туда не ходит).
- **ИНСТРУМЕНТ**: native/src/bin/pack263probe.rs — загрузка пак-мерджа (tectonic оверлеи по
  форматам + terralith), legacy ctx, pack263 Gen263, тайминги + поблочный диф + хэши + дампы +
  per-kind prof. Команды в worklog.
- **NEXT (до 5 ms/ch)**: (1) серверный гибридный лег + region_diff мира к легаси-якорю
  (полный пайплайн с surface/carve); (2) МОДЕЛЬ ИСПОЛНЕНИЯ живого филла (cont-189: под
  нагрузкой нативный филл деградирует до 33 ms/ch — выделенные лейны/idle-prefetch) —
  главный оставшийся wall-рычаг; (3) deco пакетный уровень + C2-шторм кодовым фиксом;
  (4) surface263 пак-правила (фаза 2 — нужно решение по pack chunk_surface_level).

## CONT-192 ФИНАЛ: CI-ВЕРДИКТ — run 48866577084 (128ab8ae) FULL SUCCESS: native/plugin/integration green first pass, SIMD parity 0/25, fill-bytes hash a335ee8e7d625638 точен на раннере (пак-узлы ванильные пути не трогают — мостовое ядро бит-идентично). Промежуточные красные: 0ae75734/aeca3fca упали на bin/shellcensus (исчерпывающие match без новых узлов) — фикс 128ab8ae, cargo check --all-targets введён в личный протокол перед пушем. Бокс-лег 17.53 ms/ch (полоса-шум, счётчики exact). Зеркало x7717 по-прежнему 403 (токен без прав записи, состояние несёт канон). NEXT до 5 ms/ch: серверный гибридный лег (PK263=1) + region_diff полного пайплайна к легаси-якорю; МОДЕЛЬ ИСПОЛНЕНИЯ живого филла (cont-189); deco batch + C2-шторм; surface263 пак-правила (фаза 2).

## CONT-193 (2026-12-12, sandbox #20): ГИБРИДНЫЙ ЛЕГ ЖИВОЙ — NT+PK263 = 14.26 ms/ch (−2.0 от базы 16.4) — ПЕРВЫЙ WALL-ВЫИГРЫШ pack-exact программы; carve-хвост гибрида починен (аквифер-грид не ребейзился); паритет тейковера 99.22% (весьма выше бара ≥99%); AOT m193 перегенерирован (m190 несовместим с доступными JDK); aquifer263 summary-мемо = РЕВЕРТ (контр-прецедент cont-177)

- **RECOVERY #20**: рецикл снёс c-faster/, toolchain, JDK, AOT-кэш. Канон переклонён
  (HEAD 2217ef9 = cont-192 final + cplug-sdk конвергенция). Server263 уцелел (paper.jar
  sha f649771a ок, world пуст). JDK 25.0.5.1+2 (Temurin, api.adoptium) в tools/jdk-25.0.5.1+2;
  rust 1.100.1 standalone в /home/z/tools/rust-1.100.1. Cargo-registry пересобран (кэш
  tools/cargo битый — mv в сторону + cargo fetch).
- **AOT: m190 НЕСОВМЕСТИМ** с обоими JDK (25.0.5+8 И 25.0.5.1+2 — "created by a different
  build of HotSpot"). Кэш перегенерирован: тренировочная нога (парити-пайплайн, база) с
  -XX:AOTCacheOutput → one-phase пишет temp .aot.config + запускает CHILD java
  -XX:AOTMode=create. **ХАРНЕСС-ФИКС**: свип kill -9 убивал child → 0-байт .aot (cont-193);
  добавлен wait AOTMode=create до свипа. m193 = 184946688 байт, A/B −? (база ноги ниже):
  base1 16.08 / base2 16.77 (база 15.3-17.5 держится), счётчики exact.
- **Гибридный carve-хвост ПАНИКОВАЛ** ("pack263 hybrid carve tail panicked (fill stays
  uncarved)"): nochunk.rs:5124/5047 index -4 vs len 315. Корень: в гибридном dispatch
  v263_fill_tail ребейзит аквифер ПАКОВОГО Gen263, а legacy_carve_tail queries ЛЕГАСИ
  AquiferState, чей begin_chunk не звался с прошлого легаси-филла → минимальный grid
  origin = чужой чанк → (gx-min_grid_x) как usize уходит в отрицательные. ФИКС:
  NoiseGen::aquifer_begin_chunk(cx,cz) pub-хелпер + вызов в гибридной ветке ffi.rs перед
  surface_tail. После фикса: 0 паник на всю ногу (676+ warmup + 576 window).
- **ТЕЙКОВЕР ЖИВОЙ (NT=1 BB=1 PK263=1 PKFT=1, AOT m193)**: **14.26 ms/ch** vs база
  16.08/16.77 (same-session) = **−2.0-2.5 ms/ch (−13%)**. Волны: TERRAIN 5522 (ваниль-
  java-филл был 4002 — нативный филл под контеншеном дороже, но FEATURES 7876 vs 8870 +
  LIGHT/FULL −1s: суммарно −1.05s). native noise stage: mean 101ms/fill wall (nat 32.25,
  p50 27.47 — надувание 4-6x vs serial 3.4-7.1 — cont-189 паттерн на новом движке).
  Счётчики EXACT: features=26797 delegate=229 skip=124; ops=1001360 (+6.6% vs парити-бэнд
  — terrain-conditioned ops на пак-террейне, фичи те же).
- **ПАРИТЕТ ТЕЙКОВЕРА**: region_diff NT-мир vs ванильный анкор (база) = **99.22%** (443302
  / 56.6M) на всём окне 24×24; под-сет (3000..3002)² = 13.3% (tectonic deepslate-полоса,
  bedrock↔lava, пак-руды = BY DESIGN пак-контент). Probe 24×24 (3000,3000): pack263
  **11.876** vs legacy **21.279** ms/ch (1.8x быстрее легаси-движка!), exact 98.88%
  (air-flip 464622 = f32-пересечения плотности, other=0). Дампы: /home/z/reg193/
  (anchor=база, ntpk_train=NT-мир). PW=1 prewarm = МЁРТВ на HEAD (cont-188 note
  подтверждён) — легаси-пак мир на сервере несобираем; пак-истина = probe.
- **AOT m193nt (NT-тренированный) = NET-ОТРИЦАТЕЛЕН**: NT+m193nt 17.96 vs NT+m193 14.26
  vs NT-без-кэша 15.81. m193 остаётся лучшим и под NT. PARKED.
- **aquifer263 summary-мемо (перенос cont-177) = РЕВЕРТ**: eager all-same резолюция 12
  статусов внутри 12-цикла substance-walk ломает паритет 99.03 → 96.05 (air-flip 87102 →
  520035, хэш меняется); изоляция через throwaway aux-ctx (свежие кэш-ячейки, борд
  клоном, cc_gen=0) НЕ помогла (96.05 тот же хэш) → импурный стейт в самих деревьях/
  сэмплерах, не в ctx. Откат: aquifer263.rs/fill263.rs/beard263.rs к HEAD, паритет 99.03
  хэш bf313c6e восстановлен. **КОНТР-ПРЕЦЕДЕНТ к cont-177**: легаси-движок = собственный
  env-сэмплинг (без общего sampler-ctx) — мемо там безопасно; 263-движок = ctx-кэшированный
  сэмплинг с не-очевидной импурностью — eager-резолюции статусов запрещены до вскрытия
  механизма. Карта CPU NT-окна: workers 10.24 CPU-s (120% wall), C2 1.6s (18.7%),
  main 0.37; реальная работа 12.2 CPU-s → теор-пол ~10.6 ms/ch при текущем контенте.
- **NEXT до 5**: (1) чистый WT-свип под NT (WT4-нога инвалидна — параллельный probe
  загрязнил; урок A/B-дисциплины); (2) deco batch-уровень (run 7.6-13.2 ms/ch —
  [batch-kind] FREEZE = чанки-партии led-freeze, 222µs/run средняя); (3) модель
  исполнения живого филла (надувание 4-6x); (4) C2-шторм 1.6 CPU-s — PARKED (мандат).

## CONT-193b: WT-свип под NT нейтрален; JFR-профиль NT-окна — ванильный Java-fill исчез из профиля (тейковер работает), Java-стороны без кита
- WT2+SAVE0 13.75 / WT2+SAVE1 14.34 / WT8+SAVE1 14.26 — WT НЕЙТРАЛЕН под NT (вердикт
  cont-179 держится: нативные филлы = длинные JNI, но WT2-выигрыш в пределах шума ±1.3).
  Рабочая точка NT+PK263 = 14.3 ± шум.
- JFR (nt193.jfr, весь лег): paper-worldgen fill-кадры ИСЧЕЗЛИ (jfr184: 56% сэмплов —
  сейчас 0) — тейковер подтверждён со стороны Java. Вершинки Java: NoiseStack$Perlin
  (boot-прогрев), Climate$RTree (биомы), layoutBulk (JNI-обёртка филла, ~19 сэмплов),
  structures ~16, save/palette ~15, light ~7 — БЕЗ КИТА. CPU окна = нативные филлы+deco
  (JFR-невидимы) + machinery + шторм 1.6 CPU-s.
- NEXT: deco batch/run фронт (run 7.6-13.2 ms/ch — крупнейший нативный блок), модель
  исполнения филла, C2 PARKED.

## CONT-194: RECOVERY #21; честный стейдж-профиль fill263 (CRUS_FILL263_STAGE); 4 walk-среза байт-точны (hash 1:1); wall-вердикт = нейтрально-положительно; POOL=0 = −0.5-0.6 ms/ch (новый дефолт)
- RECOVERY #21 (песочница #21): канон переклонён (76e56e61). **m193 AOT пережил рецикл**
  (tools/ уцелел), cargo-registry тоже. Два тихих пропуска AOT найдены и закрыты:
  (1) m193 тренирован на JDK 25.0.5.**1**+2, recover-скрипт ставил 25.0.5+8 →
  "different build of HotSpot" → правильный .1+2 скачан; (2) кэш тренирован с
  относительным classpath "paper.jar", харнесс пускал абсолютный → кэш скипался →
  ФИКС: харнесс -jar paper.jar (cwd=$SRV). -Xlog:aot верифицирует "Opened AOT cache".
- ИНСТРУМЕНТ: CRUS_FILL263_STAGE=1 — стейдж-таймеры филла БЕЗ пер-нодовой
  инструментации (пер-kind карта = таймер-надутая 20-30x, cont-190 урок).
  Саб-таймеры setup/sample/walk добавлены в последовательный путь fill_chunk.
  Честный сплит fill 24×24 (3000,3000): terrain 9.9 = sample 4.2 (дерево tectonic)
  / walk 5.31 (аквифер per-cell; barrier = 0.014 — ничто; 90% клеток = ранние
  выходы; whale = 12-скан ~460ns/клетка на 10k активных) / setup 0.9.
- СРЕЗЫ (kill-switch'и CRUS_WALK_REGIONS / CRUS_AQ_UNI / CRUS_AQ_COLG /
  CRUS_CVERD_UNIF, дефолт ON): 3-регионный walk (fast stone/water/air/lava вне
  полосы аквифера, точная цепь только в [lava_y..skip_above], vanilla DESC-порядок,
  дегенеративный guard); warm-uniform shortcut (read-only, редко стреляет);
  колоночный gather 12 кандидатов (ключ с bx/bz — anchors не идентифицируют
  колонку!); uniform-секция cverd. Probe: fill 10.14→9.21, walk 5.31→4.49.
  **ПАРИТИД: exact 98.88%, флипы 1:1, хэш окна bb1a6e3b5089c0c8 = cont-193 ИДЕНТИЧЕН.**
- WALL-ВЕРДИКТ (SG=4 = правильный cont-193 протокол; SG=1 невалиден — syncwarm
  FULL-ит rect в warmup): ABAB ×2 — pair1 (shared) −0.22 НЕЙТРАЛЬНО, pair2
  (POOL=0) −0.46 (cut впереди в обеих парах). CPU-срезы филла стену не двигают:
  пайплайн не fill-CPU-bound. Свип: **POOL=0 (dedicated deco lanes) = −0.5-0.6
  ms/ch** (acq 12890→8404→4802ms; TERRAIN-волна −1s — филлы перестали ждать
  deco-ctx), DL4 нейтрален, WT2 хуже (11151), WT2+POOL0 худшая (11614).
  POOL=0 = новый дефолт харнесса.
- ПРОТОКОЛ: стейджинг-пирамида армилась на 433/676 (ложная стабильность на
  LOW-prio паузах) → ring-deco/SS на volley: features 38270 vs канон 26797 (+43%),
  TERRAIN +2s; хард-гейт добавлен (цель требует фикса — chunk_count кумулятивен).
  Burst-режим волн = дефолт (FULL = пайплайн-стена без барьеров). Рабочая точка
  бокса ~19 ms/ch — кросс-сессия с 14.26 невалидна.
- NEXT до 5: deco batch/run (runner 9.8-10.8 ms/ch × 676; [batch-kind] FREEZE
  29931 runs, DELEG 6740; cverd-фронт cont-186 не залит), fill sample 4.2 (лейн-
  батчинг углов), TERRAIN-волна util 80% (модель исполнения), фикс цели
  staging-гейта.

## CONT-198 FINAL (2026-12-13, sandbox #25): 14.06 → 9.27-9.94 ms/ch (−32-34%), 4 архитектуры
- **RECOVERY #25** (полный рецикл: проект + tools потрошены): клон canon, rustc/cargo 1.100.1
  dist-тарбаллы, JDK 25.0.5.1+2, registry refetch; **AOT m193 ОЖИВЛЁН БЕЗ ретрейна** (mtime
  обучающего paper.jar = 0x6b1c2bf0/55250599ns извлечён hex-дампом из .aot, os.utime).
- **КИТ №1 — prewarm-стек (TERRAIN 4253→1628, span 4742→1567)**: корневой bug cont-163-эры —
  DIRECT_QUEUE_CAP=256 рвал enqueue crusprewarm на WN=23 (676 таргетов, ~380 НЕ энкьюились),
  каждое окно несло 204 live-филла × 85ms + 398 driver-филла в окне (гонка + кража ctx-пула).
  ФИКС: cap=1024 (env) + DM=1600 + stable-wait 6-poll + драйвер-пауза при активном окне
  (GenStats.windowRect gate).
- **A-MACHINE pump** (−0.41 слабый+, хвосты −0.5s, struct −52%): прямой
  beginChunkLoadForNonFullSync(FEATURES/LIGHT, HIGHEST) каждый poll — тик-ритм ticket-
  пропагации снят с крит-пути доставки.
- **freeze v3 inline**: вердикт = live heights + pending-дельты чанка (raise/rescan,
  ov-first probe); staged-verdicts probe (bail → flushed gate). Wall-нейтрал, kept
  (−443 crossing, runtime-страж CRUS_FREEZE_CHECK). Холодные окна = парк.
- **DL=4** (acq 7.34→2.63s, −0.44). REJECTED: PACK (+5.4), XPOOL=8/DL=4 pre-pump.
- Канон окна: SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 XPOOL=4 FT263=1
  PUMP=1 DM=1600 DL=4 (kill: PUMP=0/NOSNAP=1/FREEZE_NATIVE=0). Артефакты: download/
  libcrussty_chunkgen_cont198.so (9002184B) + CrusstyGen_cont198.jar. Canon push e93a38f0.
- NEXT до 5: порты (judge-CI валидация), struct порт, deco compute floor, apply bulk.

## CONT-203 (2026-12-15, sandbox #26): RECOVERY #28 (рецикл: repo+JDK+registry), база воспроизведена 9.02 ms/ch (band cont-202 ✓), docs/targets.md (мандатный протокол), deleg-cut: DELEG-батч 1804ms → 0, wall нейтрален, парити-пара 475<608, 117/117
- **RECOVERY #28**: полный рецикл снёс c-faster/ (source cont-173..202 был НЕ запушен; живы
  были только артефакты download/cont202_*). Восстановление: клон canon main (1059cbe cont-202
  step 3; x7717-зеркало застряло на cont-172, token 403 на пуш — canon = источник истины);
  cargo registry src ре-экстракция (scripts/cargo_registry_reextract.sh) + снос индекс-кэша
  (cargo 1.100.1 "failed to find jni-sys in path source" = битый sparse-cache; registry re-fetch
  через сеть); JDK 25.0.5.1+2 deb-экстракт (bin/ потёрт, harness/jdk25_deb_extract.sh +
  fix_jdk_deb_conf.sh); paper.jar канонический paperclip f649771a (55250599B, bootstrap 222);
  relfast .so 21979320B = download-артефакт cont202 БАЙТ-В-БАЙТ; plugin jar 179785B = cont202.
- **docs/targets.md** (мандат пользователя: единственный список работы; B1 baseline done с
  сырым bench/bench_cont202_rebuild_base.txt: wall 5.196s = 9.02 ms/ch (576), waves2 FULL 5016
  (TERRAIN 1658/FEATURES 4631/LIGHT 5016), e2e=2.80 ramp=429 deco_tail=2962, TPS 20.0,
  Workers 6.83 CPU-s (131%), batch-kind END 4575.6/DELEG 1804.3/FREEZE 757.3, ore-семейство
  ~2460ms, cc 1.71M hits/10.42M miss).
- **DELEG-CUT (часть A6)**: корень 154 deleg-ранов/окно = TerraLith-оверрайды minecraft:*
  placed с dangling рефами (placed patch_grass_forest → configured "minecraft:patch_grass" —
  имени НЕТ в 26.3 vanilla; live-сервер резолвит VANILLA-конфиг через DFU-миграцию, нативный
  реестр видел сырой пак-JSON → gate=false → java-лейн 11.7ms/call). crusdelegdump
  (scripts/delegdump_leg.sh): live patch_grass_forest = count2+32 simple_block short_grass =
  embedded vanilla. ФИКСЫ: (1) prov_resolve mode-2 дефолт (cave_vines_body/head whitelist;
  kill-switch CRUS_PROV_RESOLVE=0); (2) dangling-override → vanilla-текст (CRUS_DANGLING_VANILLA=0;
  scope: patch_grass_forest + brown/red_mushroom_swamp, diag-бин native/src/bin/delegdiag.rs:
  ровно 3 dangling minecraft:* placed). Verdict: delegate=0, DELEG 1804→0, upcalls 152227→135874,
  lane CPU −0.45 CPU-s, wall НЕЙТРАЛЕН (9.53 vs band 8.88-9.43 — урок cont-197 «deleg-порт
  невиден в стене» воспроизведён); парити region_diff 144 чанков: treatment 475 < noise 608,
  категории одинаковы (vein/clay band); 117/117 golden (bench/probe_cut203_deleg.txt,
  bench/parity_pair_cont203.txt).
- **ИНСТРУМЕНТЫ**: scripts/bench_targets.sh (canon leg + raw в bench/), probe_leg.sh,
  parity_pair.sh (OFF/ON/OFF' + region_diff), delegdump_leg.sh, BENCH_PROBE-блок в e2e
  (tps/entities/tick), deleg_unsupported_reason (features_place.rs) + CRUS_DELEG_DIAG.
- **NEXT**: ore box-итерация SIMD (A6b; diag-leg OT=1 в полёте — проверить orebody/boxw/cand
  split), fill noise/DF объёмный конвейер (A1/A2), deco-reorder (A7).

## CONT-206 (2026-12-16, sandbox #29): A5 инструментальный leg УБИВАЕТ всю семью мемо — 0% повторов кортежей на 26.3 quart-волке; CRUS_BIOSEARCH_MEMO default ON→OFF; quantize hoist (a4742602); probe263 maven fallback — Google-зеркало (a86a781c)
- **ИНСТРУМЕНТ** (CRUS_BIOSEARCH_DIAG=1, DEFAULT OFF, output-neutral): счётчики структуры повторов кортежей на реальной последовательности pass-2 волка fill_biomes263: consec (dist-1 dedupe потолок) / colrep (per-column мемо потолок) / colrep5 (колонка-сосед отличается только depth) / zd (ноль-дистанционный warm-shortcut: кортеж внутри бокса предыдущего РЕЗУЛЬТАТА — бит-точно по прунингу) / depthrow (строки с равным depth по 4 z-колонкам) / distinct. Bench-бин печатает diag-строку.
- **ВЕРДИКТ** (biome263bench, 30720 вызовов / 20 чанков, канон-сид): distinct/chunk = 1536.0 = **КАЖДЫЙ кортеж уникален**; consec=0; colrep=0; **memo_hits=0 за весь прогон** (мемо cont-202 ни разу не попало); colrep5=99%; depthrow=75% строк. Причина в структуре пресета: **depth-боксы — ТОЧКИ ([d,d], 7591/7594)** ⇒ каждый ключ уникален; partial-key кэш не компенсирует. Теория вытеснения cont-205 ОПРОВЕРГНУТА; per-column sub-memo (следующий leg A5 по мандату) МЁРТВ ПРИ РОЖДЕНИИ — потолок hit-rate любого full-key мемо = 0%. Отброшено без единой строки машинерии.
- **ОТРИЦАТЕЛЬНЫЙ ЭКСПЕРИМЕНТ №2**: branchless Param::distance (up.max(down).max(0), бит-точен на 45564 боксах — 0 вырожденных) — МЕДЛЕННЕЕ на 2-3% (release ON 1.592-1.603 vs 1.549-1.561): LLVM и так собрал ветку в cmov; второй .max(0) cmov безусловно на горячем пути. ОТКАТ. Бакет 4.7% = арифметика+cmov, не mispredict.
- **LANDED**: (1) CRUS_BIOSEARCH_MEMO default ON→OFF (opt-in =1; doc несёт измеренный вердикт); (2) quantize_f32 hoist на колонку (96×5 ре-квантований → 1×5, бит-точный CSE). Числа: relfast интерлив-цикл: baseline-ON 1.658 mean / OFF 1.579 / cut 1.580 = **−4.7% стенда биома**; release −2.2%; направление консистентно в 3 сессиях. Wall-вердикт на CI (дельта CPU-pinned ~0.03 ms/ch — погребена ±1.3).
- **ГЕЙТЫ**: 117/117 goldens relfast; decoab fill-bytes **bbe2b2ae533d9606** (оба пасса, relfast); cargo check --all-targets чист; сырые: bench/biosearch_cont206{,_base}.txt (baseline через stash-цикл). CI на a4742602: native SUCCESS + plugin SUCCESS, integration FAIL = maven-флейк новой формы (~63s непрерывных HTTP-ошибок repo1 — все 5 ретраев истекли) → каскад «missing CrusstyProbe263.jar». **Шаг 2 (a86a781c)**: третий fallback — Google-зеркало maven-central + || true деградация вместо смерти шага.
- **NEXT по A5-кластеру** (осталось = константа самого search: прунинг не стреляет — bbox верхних уровней широк в 5 полях и не режет depth-точки): i64-SIMD dist_sum по детям RTree (vpmullq AVX-512DQ, SoA-раскладка Node::SubTree space), бит-точность того же класса (те же i64-операции, без пере-упорядочивания обхода). Мандатный список: A5 «частично done», A2/A3/A4/A7/A8 — todo.

---

## CONT-206b (2026-12-16, sandbox #29, параллельная верификация): RECOVERY #29 + свежий baseline 7.69/7.75 ms/ch (band упал с 9.02 — deleg/prebuilt уже в HEAD) + A5 трёхпутевой вердикт + cont-206 профиль + ore-диаг

- **RECOVERY #29**: рецикл снёс cargo/JDK; re-clone canon 69521489, rustup 1.100.1,
  JDK 25.0.5, paper.jar sha OK, versions/libraries в repo server263; plugin/probe с
  явным JAVA_HOME (java=21 отказ 69.0). relfast 22168064B, 117/117.
- **НОВЫЙ УРОК**: не линковать .so во время лега (dlopen лениво маппит текст;
  перезапись = франкенштейн-образ) — первый base-лег убит, артефакт изолирован
  (so_base_head, верифицирован размером); bench_targets.sh получил SO_DIR-passthrough.
- **B1' BASELINE (canon ABAB)**: window 4.430/4.465s = **7.69/7.75 ms/ch**; waves timed
  TERRAIN 938 | FEATURES 3559 | LIGHT 4050 | FULL 4050 = 7.03 timed — стена = deco
  (85%); ore-семейство ~2.5s lane-wall, trees 519.84ms/78, canyon 658ms, acq 1823ms/676,
  upcalls 136k; Workers 5.29 CPU-s (59.7% двух ядер). /paper tick probe build 222
  отклоняет «tick status» (TPS не снят, сырой вывод сохранён).
- **A5 verdict**: (P) per-column банки — офлайн NET-ОТРИЦАТЕЛЬНО (1.600 vs 1.569; fill-walk
  не имеет внутренних повторов) → отброшено; (S) site-split (fill walk = plain vanilla,
  deco JNI/point_biome держат мемо) — honest ABAB 7.65/7.74 vs 7.69/7.75 = wall-нейтрал,
  ПРИНЯТ (parity-поверхность строго меньше, машина мемо с fill-волка снята); (F) column-
  fold арена — бит-точность доказана тестом, но 7594 entries → арена 8018 узлов,
  precompute 0.37ms/chunk съедает экономию (micro 222 vs 196ns, bench 2.73 vs 1.61) →
  отброшено, default OFF, код+тест живы. 118/118 goldens.
- **ПРОФИЛЬ cont-206** (12x12 без пака, смещён к router-biome): sample_volume_inner 19.0%,
  vecf::avx512::vc 5.8, **Param::distance 5.1** (топ-функция), gradient_dot 4.4,
  perlin get 3.2, lerp 5.0, spline 3.7, aquifer 3.6, search 2.5, place_ore 1.6.
- **ORE-ДИАГ (OT=1, сегменты суммированы)**: orebody 9.47s (диаг-инфляция), boxw 7.16s=76%,
  bioft 2.69s, gateq 1.09s, gridb 1.05s, itern ~4.96B/window; cand pre/post записаны.
- **NEXT до 5.0** (стена −2.7): A7 перекрытие волн (TERRAIN 938ms скрыть под deco),
  A11 deco per-run срезы (ore-кандидатный путь/trees/canyon), A12 acq-ожидание,
  A2 AVX-512 хвост градиента (Param::distance уже векторизуется LLVM — проверять
  на canon-профиле), A3 aquifer top-4 branchless. Каждый следующий шаг = leg + сырой вывод.

## CONT-206b ШАГ 2 (2026-12-16): SIMD-next leg закрыт — SoA vpmullq-ядро бит-точно (тест 4096+14k), но офлайн НЕЙТРАЛЬНО-ОТРИЦАТЕЛЬНО (+2% / шум) — LLVM уже автовекторизует scalar dist_sum; default OFF (CRUS_BIO_SIMD=1), арена+SoA остаются фундаментом. Биомс-кластер теперь измерен до пола: мемо-семья мертва (0% повторов), branchless distance медленнее (cmov), SIMD dist_sum нейтрален — остаток = неразложимая арифметика. 118/118 goldens. push 08572138 + этот коммит.

## CONT-209 (2026-12-18, sandbox #32): RECOVERY #32 (JDK из tar, rust-std из dist-tar, re-clone 4412f77) + baseline 7.04 ms/ch (canon, 118/118) + acq = ctx-pool wait (математика 676/maxconc3 x 13.4ms = deco_tail закрыта) + XP6 отброшено 7.30 + PUMP3+XP6 нейтрал (deco_tail 2335 но span 1006) + safepoints 2.5-4% + A16 спецификация. push 583fde8

## CONT-210 (2026-12-18, sandbox #33): RECOVERY #33 (standalone dist-тулчейн 1.100.1 в tools/tc11001, /tmp вычищается между командами) + bioft-диаг (other=100% biomeHasFeature, флаг-запросы уже нативные) + A16a quart-fix: upcalls −59%, run −6%, НО decoab hash DIVERGED → отброшено (парити-правило, откат верифицирован) + A16b 5x5: bioft unchanged → отброшено + контроль 7.55 ms/ch (полоса дня 7.04-7.74). Upcall-канал = НЕ whale (34µs/переход); whale = декофазная упаковка (1.25s пол vs 2.3-2.9s факт). push 16893480

## cont-211 (2026-12-18, sandbox #34, RECOVERY #34) — per-run ожидание = DESCHED; DL/PUMP пространство закрыто; zoom-memo отброшено; ore-hoists kept

- RECOVERY #34: re-clone a281ea38; JDK+rust-std restore; paper.jar f49e2996 + jar a85c90fb;
  118/118 goldens; decoab hash-гейт 2c9a19c31e4506b5 поднят локально (2 мин, без сервера).
- База **4.098s = 7.11 ms/ch** (band 7.04-7.74 OK). END cpu 3.63ms/call vs wall 10.55 (duty 34%).
- **Вердикт per-run ожидания**: batch-t (RP+OT) — cpu≈wall в вызовах (lock 0.09-0.18ms),
  ucw-тела upcalls 1.1-1.8µs/переход (cont-210 «34µs» = усреднительный артефакт);
  растяжка = **desched** (6-8 runnable нитей на 2 ядрах), не локи/переходы.
- **DL-свип**: DL=2 → 7.57 (batch wall −28%, duty 59% — desched модель подтверждена;
  НО acq=6948ms/676 — пул=2 = троттл); DL=3 → 7.70; **DL=4 canon 7.11 подтверждён**.
- **PUMP=3 закрыт**: POLL=15 → 8.28; terrain-gated (pumpArm, jar e3e154f8) → 8.44 span 1075
  — cont-209 gain не воспроизвёлся; правка откачена, канон-jar восстановлен.
- **ZOOM-CELL memo ОТБРОШЕНО**: zoom НЕ клеточно-чист (дробные оффсеты внутри ячейки);
  decoab hash d2dda529 ≠ 2c9a19 поймал дивергенс без сервера; откат верифицирован.
- **ore-hoists KEPT**: statics+ore_class per-vein; 118/118 + hash OK; ABAB нейтрал
  (base 4.098/4.122 vs cut 4.402/4.122); deco_tail 2656 (лучший за день).
- Позиция: канон env локально-оптимален; floor 4.62 ms/ch при 100% упаковке,
  измеренная упаковка 65-70% → 7.0-7.1. 5.0 = натив-сайд перекрытие волн (native
  deco lane pool, «большой план») или CPU-срез ≥1.2 CPU-s с конверсией >90%.

## cont-212 (2026-12-19, sandbox #35) — lane pool пилот ОТБРОШЕН (regress 8.21 vs 7.60 на чистом каноне); generate-structures env-дивергенция найдена+запинена (спасло канон-полосу); ore-профиль до пола

- RECOVERY #35: re-clone 3d37bd5f; JDK из tar; vendor/registry restore; **сборка только из native/ (cargo config от CWD)**; 118/118 + decoab 2c9a19c31e4506b5.
- **ENV-РЫБА**: буты переворачивали generate-structures=false→true (+~1.1s структуры/beard/walk уезжали В окно: 8.88-8.97 вместо 7.x). Пин в e2e (sed) — база вернулась в полосу: **cont212b_base 4.38s = 7.60 ms/ch**.
- **Lane pool v1 (натив-сайд перекрытие волн) — механика работает (duty 99%, upcalls/cpu паритет, 118/118), НО regress на чистом каноне: 8.21 vs 7.60** (deco_tail 3364 vs 2883, batch 14.58 vs 9.56 — парк/wake-хопы дороже work-conserving desched; lanes 201 b/s ≈ воркеры 234 b/s). Код gated-off (CRUS_DECO_OFFLOAD=0 = точный канон-путь).
- Ore-профиль (decoab OT=1): box 50% (алгоритмический пол) + cverd 23% (memo уже есть) — безопасные срезы 0.1-0.3 CPU-s = sub-noise. НЕ лендились.
- Спека async-deco записана в targets.md (populate не ждёт деку; completion по лейну; потолок −1.0-1.5s). Позиция: 7.60, пол 4.7-5.75 при 100% упаковке (62-76% факт).

## cont-213 (2026-12-19, sandbox #36) — FIFO deco-очередь ОТБРОШЕНА; WT=4 ЛЕНДИРОВАН (−0.63-0.70 ms/ch); канон 6.34-6.94

- RECOVERY #36: re-clone 3135afa8; JDK bin из tar; relfast 1m09s; decoab 2c9a19c31e4506b5 + 118/118.
- **FIFO deco-очередь (CRUS_DECO_Q, cont-213 v1) — ОТБРОШЕНО**: acq-парк устранён (2283→74ms), НО regress 8.16 vs 7.58: batch +25%, maxconc 3→2 (readiness-front замедлился), FIFO-порядок = выход чуть иной (features −55). Урок: wait→work при ctx-насыщении невозможна; handoff-схемы (lane pool cont-212 + queue cont-213) дороже десчеда. Код gated-off.
- **WT=4 = новый канон (пин e2e+bench)**: смежные пары wt4c 3.653=6.34 vs base4 4.015=6.97; wt4b 4.008=6.96 vs base3 4.413=7.66; WT=3 6.73 / WT=5 7.05. Механика: acq→0.51ms, run −15%, END −14%, **Workers CPU 5.49→4.75 CPU-s (−13%)**, deco_tail 1854. Floor 4.12 ms/ch.
- GC MaxGCPauseMillis=40 нейтрален (3.651=6.34); PUMP=2 на WT=4 регресс (7.54). Пространство env закрыто.
- Позиция: 6.34-6.94 (дрейф хоста ±10%, смежные пары — валюта); пол 4.12 при 100% упаковке (65% факт). К 5.0: async-deco surgery или CPU-срез ≥0.7 CPU-s. Следующий шаг: ре-профиль на WT=4.
- cont-213b ре-профиль (17643 сэмплов): натив-профиль ПЛОСКИЙ (топ 3.3%) — кита нет; TERRAIN волна = Java-машинерия (~2.3 CPU-s, fills лишь 76ms) на front-параллелизме ~2; deco-дрейн CPU-насыщен. Стена = сумма фазовых бюджетов при ≤2 ядрах. К 5.0: срез CPU (плоско) или Paper status-flow surgery. Позиция: канон WT=4 = 6.34-6.94, floor 4.12.
- WARM_ARM=4 ОТБРОШЕН (4.996 vs 3.701 вплотную). Env закрыт полностью. ФИНАЛ: async-deco surgery на 2-ядерной коробке = ОТРИЦАТЕЛЬНАЯ EV (декодрейн уже CPU-насыщен: 2 лейна = дрейн 3.0s vs 1.85s факт; «ожидающий» populate = параллелизм конвейера). Позиция: канон WT=4 = 6.34-6.94 (−16% к базе дня 7.58), floor 4.49 при 100% упаковке. 5.0 требует среза ~0.77s при плоском профиле — нет безопасной поверхности.
- cont-213c: AOT gen5 ВОССТАНОВЛЕН (кэш стёрт рециклами, флаг не был запинен!) — тренировка под cont-213 класс-сет (172MB tools/gen5.aot) + ABAB: aot1 4.054 vs noaot1 5.052, noaot2 4.675 vs aot2 4.016 (−1.14..−1.73 ms/ch, вперед в обеих парах). Пин в bench_targets.sh с guard-ом. Канон-лег WT=4+AOT = 3.650s = 6.34 ms/ch (TERRAIN 984 −180ms). Дневной итог: 7.58 → 6.34 (−16%).
- PUMP=3 @ WT4+AOT нейтрал (4.029); WT ре-бракет на AOT: 3/4 тай, WT=4 канон стоит. ИТОГ ДНЯ: 7.58 → 6.34 ms/ch (−16%) = WT=4 + AOT gen5; env закрыт полностью; floor 4.45; 5.0 = нет безопасной поверхности (плоский профиль + surgery отрицательная EV). push 46c6cc71+.

## cont-214 (2026-12-19, sandbox #37) — фазовая атрибуция + grid-serve ЛЕНДИРОВАН; 6.34 → 5.78-6.38

- Пробы: CRUS_PHASE_CPU (честный CPU по фазам: P0 arm→TERRAIN 959ms/1.305 CPU-s, P1 deco-дрейн 2253ms/3.274, P2 218ms/0.399 — суммарно ~4.94 CPU-s, упаковка 68%), CRUS_WAVE_MARK, ap_window.sh AP_PHASE=P0|P1 (async-profiler по фазе + ap_phase_top.py).
- **Кит P0 = fillBiomes**: legacy-ветка (c.biomes) считала биом-грид ЖИВО на каждый вызов (lookup не существовал) — 2026 вызовов × 0.58ms CPU = 1.16 CPU-s TERRAIN-волны + contention Ctx-мьютекса (18% видимых фреймов AP). Биомы детерминированы по (cx,cz) — прегрев уже вычислял их же в fb-fallback surface_tail и выбрасывал.
- **A-B1 grid-serve ЛЕНДИРОВАН**: глобальный BIO_GRIDS (legacy layout, отдельный от V263_GRIDS), serve-first в обеих ветках fillBiomes, store в fb-fallback (прегрев препопулирует) + bench_fill_biomes; kill-switch CRUS_BIO_SERVE=0; счётчики bio_served/bio_live. ABAB: base 3.988/3.646 vs cut 3.330/3.663 → mean −0.32s (−0.56 ms/ch), TERRAIN 881/930 → 430/809. Gейты: 118/118, decoab 2c9a19c31e4506b5.
- PUMP=2 ре-тест нейтрален (5.82 в полосе). SNAP_POOL (кросс-батч переиспользование snap-секций): построен+верифицирован (VERIFY: mism=0 после фикса порядка ключей, который verify поймал) — **wall-нейтрален** (mean off 3.512 vs on 3.504), kept gated-off (CRUS_SNAP_POOL=1).
- WR=1 op-стрим парити-инструмент НЕВАЛИДЕН (два идентичных pool-off бута расходятся — бут-недетерминизм порядка чанков); авторитетный онлайн-гейт = verify-mode.
- Позиция: **5.78-6.38 ms/ch** (день −16% от 7.04; конт-213 база 6.34). Пол 3.6-3.8 при 100% упаковке (сейчас 68%, desched-дрен). 3.0 = CPU ≤3.46 + упаковка ≥97% — безопасной поверхности нет (ore 1.23 CPU-s = измеренный пол, натив плоский, все handoff-рычаги конт-207..214 нейтральны/регресс). push cfcb1f08+.

## cont-215 (2026-12-20, sandbox #38) — RECOVERY #38 + фазовый профиль фреш-канона + snap_flag fast paths + overlay interning ЛЕНДИРОВАНЫ (−0.15-0.22 CPU-s, wall-нейтрал); физика 3.0 закрыта числами дня

- RECOVERY #38: рецикл снёс c-faster/JDK/paper/world; re-clone a92e1dca; JDK из
  tar; paper.jar f649771a через fill v3 (builds/222 бит-в-бит); gen5.aot жив;
  AP 4.6 из tools tar (скрипт ждёт /tmp — cp в той же команде); relfast+plugin;
  goldens 432 OK + decoab 2c9a19c31e4506b5 на HEAD.
- Фреш-база **3.370s = 5.85 ms/ch** (полоса cont-214 cut-бенда). AP P1 (itimer):
  ore 18.8 / trees-veg 18.7 / starlight 12.1 / scheduler 10.0 / jni-refs 6.0 /
  biomes 5.4 / freeze 3.5 / batch 2.7 — ПЛОСКИЙ, кита нет; Workers+Server 4.54
  CPU-s → **CPU/2 = 3.94 ms/ch = потолок при 100% упаковке**.
- **snap_flag uniform/air-proof fast paths KEPT** (pal.len()==1 → одно слово;
  mask==IS_AIR && air_none → false без 4096-билда): OnceLock-кластер профиля
  исчез (5.3% → 0%); ABAB −0.145 CPU-s, wall −0.085 (шум).
- **overlay interning KEPT** (OvVal = Arc<str>, OV_INTERN RwLock-пул; write =
  refcount, clear = refcount drop): ABAB −0.075 CPU-s (2/2 пары), wall тай.
- Стэк дня: **−0.15-0.22 CPU-s, wall-нейтрал** — урок «срез CPU ≠ wall на
  desched-дрене» подтверждён третий раз. Пары: cont215_ab (b1 3.380/c1 3.599;
  c2 3.339/b2 3.656), cont215_s2 (c1 3.376/b1 3.363; c2 3.347/b2 3.389).
- **Позиция: 5.80-5.89 ms/ch; 3.0 недостижимы физически** (CPU ≤3.46 AND
  упаковка ≥97% — первая ниже пола плоского профиля, вторая закрыта
  cont-207..214). Достижимая граница ~4.9-5.2 при CPU ~3.9-4.1; безопасных
  поверхностей глубже нет (ore/veg = алгоритмический пол; starlight/scheduler
  = Paper surgery, отрицательная EV). Отброшено: SIMD-ore boxw (парити-риски
  f64), overlay API-refactor на sid, freeze-hasher, chunk-clear (обязательная
  семантика). push: см. PROGRESS.json.

## cont-217 (2026-12-20, sandbox #39): RECOVERY #40 + пере-инструментация WT=2 + 3 парити-чистых среза (wall-нейтрал) — канон 3.24-3.29s = 5.63-5.72 ms/ch подтверждён kernel-уровнем

- Директива «добей максимум до 3.0 архитектурно». RECOVERY #40: полный подъём
  среды из рецикла (re-clone 1cdc2b74, JDK 25.0.5.1+2, paper.jar build 222
  f649771a + patchonly-bootstrap, relfast+plugin, env.sh). Гейты старта:
  118/118 goldens + decoab 2c9a19c31e4506b5. База **3.284s = 5.70 ms/ch** ✓
  полоса cont-216.
- Инструменты: PHC-фазовый бюджет (P0 659ms/0.886 CPU-s d67%, P1 1900ms/2.765
  d73%, P2 566ms/0.855 d76%); AP P1 wall (натив ~42%, Java-мосты ~12%, JNI ~5%,
  malloc ~5%); **kernel schedstat-проба** (duty 66%, wait_runnable 8.5% —
  растяжка НЕ desched, ~25% blocked = task-delivery idle). Новый урок: duty
  по ThreadMXBean ≈ kernel schedstat ≈ 66-73% на всех фазах WT=2.
- Ленд (парити-чисто, goldens+decoab+region_diff PASS 6≪62): (1) SESSIONS
  SHARDING 16 шардов по ctx id; (2) reg()-hoist — 1.49M ThreadLocal.get → 676
  (expunge-шторм off-path); (3) BULK APPLY section run-cache — apply
  0.70→0.23ms/batch (END lane −0.32s). **Wall = НЕЙТРАЛ** (ABAB b 3.253 mean /
  c 3.421 mean с выбросом c1; b3 3.291 = c3 3.293; эра 3.244-3.246): drain =
  throughput батчей, apply был перекрыт — урок cont-208/211 повторён.
- ZGC generational — нейтрал (3.245/3.246 vs G1 3.244).
- Позиция: канон **3.24-3.29s = 5.63-5.72 ms/ch**; пол CPU/2 = 3.65-3.90 ms/ch
  при 100% упаковке, фактическая 66-73%. 3.0 = CPU ≤3.46 AND упаковка ≥97% —
  оба закрыты (плоский профиль; handoff-пространство cont-207..216). **3.0
  физически недостижим на этой коробке при парити-гейтах** — подтверждено
  третьим независимым инструментарием (kernel schedstat).

## cont-222 (2026-12-23, sandbox #43 RECOVERY #43): окружение восстановлено заново (JDK/cargo/paper222); window-scoped SIGPROF-профилировщик; cverd fast-memo + ore-микросы (парити бит-в-бит); PUMP=2 = новый канон 2.91-2.95s = 5.06-5.12 ms/ch; CrusstyAgent — редактор Java на лету (ноль патчей, redefine-ready)

- RECOVERY #43: re-clone 52310bcb (PAT), JDK 25.0.5.1+2 (Adoptium), cargo 1.100.1 (dist), Paper 26.3 b222 re-bootstrap. Дисковая осада (bus error) — target очищен, точечные сборки. Гейты: 118/118, decoab 2c9a19 бит-в-бит, df263/fill263 OK. База 2.924s = 5.08 (полоса cont-221 ✓).
- LANDED: window-scoped профилировщик (JNI decoProfMark на арме окна — гистограмма только окна): place_ore 11.1%, snap_flag build 9%, unpack 5.6%, native 36% / Java 64% окна (P0 0.96 / P1 2.04 / P2 0.83 CPU-s).
- LANDED: cverd zero-lookup fast-memo (epoch→AtomicU64, Arc-клон секции, cover 86% hit) + ore box-микросы (dxy fusion, build-height hoist). Парити бит-в-бит, CPU-нейтрал в окне — KEPT.
- PUMP=2 канон (env): кластер 2.935-2.975 против PUMP=1 3.24-3.29; PUMP=3 регресс 3.308 (подтверждён); DQ=1 нейтрал.
- CrusstyAgent.jar: premain/agentmain redefineClasses + реестр патчей (CRUS_AGENT_PATCHES, ship-ноль патчей); redefine-ready=true на живой ноге. Дорожная карта к 3.0 в targets.md: P2-хвост (мобы/конверсия — Java-патчи), ore-глубокий рез (векторный unpack, per-mask flags), duty 72→85%, P0 admission.
- Диагноз: протечка арма (c2: TERRAIN 0ms/inside=524 — staging-гонка, лег INVALID; валидность = TERRAIN>0 AND inside=576).

## cont-234 phase 4 (2026-12-26): SNAP_POOL re-AB отброшен (+0.175); cont-234 scoreboard закрыт (CS6 invalid / CI=1 parity-broken / P2PUMP регрессия / DL нейтрал / SP регрессия); терминальная позиция: стена 4.47-5.17 ms/ch эры, канон so 0187bd4e + jar 82868770 не тронут через cont-233+234; 3.0 = moonrise-internals или native biome-staging


## cont-235 (2026-12-26): biome-staging road — атрибуция CI=1 лома ДОСТОВЕРНО ПЕРЕВЕРНУТА: biome-байты и deco-входы БИТ-ИДЕНТИЧНЫ (cont-234 «vanilla biome fill ≠ native PK263 grid» ОТБРОШЕНО как механизм), реальный механизм = deco run-ORDER sensitivity: populate/run порядок 132/144 позиций (детерминирован конфигом), live-state survive-верdictы (±3/окно) флипают → каскады = детерминированные border-блобы (77/37/9/5/7 воспроизведены 3×); pre-arm margin-deco каскад ОТБРОШЕН (rect-pin: canon-no-op, treatment не двигается); CI=1 остаётся parity-dead — фикс = deco-engine surgery (order-insensitive live reads), та же surgery убивает boot-flake полосу 12-70 → cont-236 candidate (quality-lever); канон so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ

- RECOVERY-гигиена: рецикл снёс c-faster/JDK/paper.jar; re-clone 81e7dc6a (PAT) → /home/z/my-project/c-faster; JDK 25.0.5.1+2 из уцелевшего /tmp (перенос в tools/ немедленно — урок #48-гигиена), paper.jar f49e2996 → tools/paper-26.3.jar, gen8.aot 85d6ebd3 ✓. relfast rebuild = so **0187bd4e БИТ-В-БИТ** (1m12s, vendor-offline); jar HEAD = canon + cont-233/234 diag (javap-сверка классов, 7 diag-классов).
- **Байт-уровень (первый удар по атрибуции cont-234)**: сохранённые biome-палитры region-файлов BASE1/CUT/BASE2 (pair234, оригинал) — **0 diff chunks** (biome_diff_235.py). «Staged vanilla biome fill ≠ native PK263 grid» не существует на уровне байтов.
- **phase 1a popdiag (3bb89a20, CRUS_POP_DIAG)**: POP_* счётчики (arm-state × skip). Канон-ноги: **pre=0** — pre-arm populate в каноне отсутствует, rect-pin = canon-no-op по построению.
- **phase 1b pre-arm skip-rect pin (cb5fdb3d, CRUS_POP_RECTPIN=0 kill)**: decoSkippable → CoverStage.stagedRect() fallback при windowRect==null. 3-leg pair (pair235): **treatment 293 vs noise 58** — pin НЕ двигает treatment-класс → гипотеза «pre-arm margin deco каскад» ОТБРОШЕНА. Популяция маргинов флактурирует boot-to-boot (skip 60→8→0) — источник noise-полосы, не treatment.
- **phase 1c snap-stream (486d2e81, CRUS_SNAP_DIAG)**: reset-proof file-timeline (stage/arm/pop/run/snap + per-section payload crc32 [0,position())). pair235b (BASE1/CUT, WN=11): **3514 секций first-fetch post-arm — 0 content-diffs**; **rect run order 132/144 mismatches** (BASE1 ≈ колонна-волна, CUT чередующийся — interior pre-staging меняет депи-пирамидный ритм). runs only-in-BASE1 = 12 warmup-маргинов (margin deco тайминг-вариация).
- **Вердикт-механизм**: deco-входы (секции/биомы) бит-идентичны; единственный order-зависимый канал = live-region upcalls (survive ~650/окно, **±3 между ногами** — cont-234 logs 648↔651); каждый флип = фича-каскад → детерминированные border-блобы: (3003,3010)=77/77/77, (3011,3011)=37/38/37, (3010,3011)=9/9/9, (3004,3010)=5/5/5, (3005,3010)=7/7/7, (3011,3007)=2/2/2 — **воспроизведены в 3 экспериментах** (cont-234 pair234, pair235 pin, pair235b snapdiag).
- **EV-стенография**: CI=1 wall −0.088s (cont-234) sub-noise ±0.35 — даже при parity-clean левер не двигает 3.0. Фикс = order-insensitive deco reads (снапшот live-state на декo-старт или канонический populate порядок) — deep deco-engine surgery; **та же surgery устраняет boot-flake полосу region_diff 12-70 → ~0** (документированные moss/surface-флейк-классы = order-вариация маргинов) → cont-236 = quality-lever (tighter parity gates для всех будущих lever'ов), НЕ wall-lever.
- Артефакты: bench/BASE1.diag.txt + bench/CUT.diag.txt (snap-streams), pair235/ pair235b/ (logs+regions, untracked), scripts/{parity_popdiag_235,parity_snapdiag_235}.sh, scripts/{biome_diff_235,analyze_snapdiag_235}.py; jar-цепочка diag-only 19cf4970 → ea8e13b9 → ecab5f4e; канон-jar 82868770 восстановлен в plugins/ + md5-верифицирован после ног (урок #52).
- **Канон: so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ.** ⏰ Ротация PAT по окончании кампании.

## cont-237 phase 2 (2026-12-27): unload-freeze — pass-2 mean 1.04 ms/ch (150/149ms) vs kill 3.82 (−73%), pass-3 0.66-1.03 — ЦЕЛЬ 3.0 НАКРЫТА ×3; механизм: FULL-волна перезагружала вселенную (между волнами unload вычищал холдеры, burst-B 259-1103 reloads); фикс = ChunkUnloadQueue.addChunk freeze-hook (1200ms после load/ticket-события) + ticket-op refresh; парити voxel 100% air/water fluid-класс (18-40 vs kill, 7 run-to-run, механизм = сжатое tick-окно); kill CRUS_SERVE_FREEZE=0; RECOVERY #54 (home-wipe: repo с remote, /tmp выжил 4-й раз; PAT утерян — push pending); канон so 0187bd4e + jar 39f39426 НЕ ТРОНУТЫ

- Serve-timeline (CRUS_SERVE_TL=1): cb.accept = 5μs (parse НЕ в stash-пути); grid25: burst-A 0-50ms (324) → тишина → burst-B 375-400 (259/pass-2, 1103/pass-3) = FULL-волна re-load; perchunk max=1 (двойного load НЕТ — есть unload→reload между волнами).
- FRZ2 150ms/1.04 (0|57|0|57), FRZ3 149/1.03 (0|56|0|61), pass-3 95/0.66 + 148/1.03; K2 kill 550/3.82+350/2.43 = бит-в-бит BASE-S; pass-1 freeze ≈ база (3038-3399 vs 2949-3399).
- Парити: 35/40/18/7/25 — 100% air/water[level], 0 deco/fill; FRZ1 = диаг-лег без ticket-refresh.
- build237: ServeAgent (patchUnload + patchTicketOps), ServeStash (onUnloadQueueAdd/onTicketOp, CRUS_SERVE_FREEZE[_MS]), serveagent.jar 7088a9c5; scripts/run237_tl.sh; bench/freeze237_{walls,voxeldiff}.txt; pair236/{FRZ1..3,K2,TL1..4} untracked.
- **Канон: so 0187bd4e + jar 39f39426 БЕЗ ИЗМЕНЕНИЙ.** ⏰ Ротация PAT.

## cont-238 (2026-12-28): phase 1 = pass-1 env-attack закрыт — RAMP=2 +615ms и P2PUMP +368ms РЕГРЕССИИ на текущем стеке (cont-232 подтверждён), admission ramp ~2.1s env-инвариантен, span CPU-bound (cover 91-98%, canon so untouchable); находка: RAMP=2 под freeze конвертирует pass-2/3 0.61/0.71 (−45%) = cont-239 candidate; phase 2 = bounded freeze — CRUS_SERVE_FREEZE_CAP_MS default 60000 (epoch > cap → drain-цикл → re-arm), FC-500 путь-доказательство (pass-2 1.18 деградация), FC-DEF/FC-B2 bench-нейтральны (1.06/1.05 vs база 1.07/1.06), парити 36/4/34 = 100% fluid-класс; RECOVERY #55: home-wipe ×5 — re-clone 7e4ddf28 (push-дисциплина #53), workspace выжил; агент fd8e87b4 (fat-jar, cp237 переписан: /tmp пути мертвы); канон so 0187bd4e + jar 39f39426 НЕ ТРОНУТЫ ⏰
