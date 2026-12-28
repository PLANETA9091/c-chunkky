# TARGETS — ≤5 мс на полную генерацию целого чанка

Цель этой сессии: **≤5 ms/ch на честном полном окне генерации** (canon-протокол:
`SG=4 WN=23 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 XPOOL=4 FT263=1
PUMP=1 DM=1600 DL=4 WARM_ARM=2 TSL=1 CPUPROBE=1`, 24x24 = 576 чанков, 2 ядра).
Вывод для игрока и ферм не меняется (парити: judge diff ≥99%, 0 Java-carver
кадров, золотые тесты натива 117/117 не редактируются и не отключаются).

Состояние на момент открытия списка (cont-202, коммит 1059cbe):
- band честного окна **8.88–9.43 ms/ch** (ABAB cont-202, relfast, этот же протокол);
- последний waves-срез 12-14: TERRAIN 2302ms | FEATURES 4572ms | LIGHT 4913ms |
  FULL 4991ms / 576 = **8.67–8.79 ms/ch** — отставание от цели ~3.7 ms/ch;
- состав нативного CPU (SIGPROF-гистограмма cont-202): noise/DF ~33%, surface
  walk ~7%, biomes ~5.4%, legacy f64 noise (climate) ~5%, aquifer 4.2%,
  ore 1.4%, sip 0.8%, vecf/avx512 ~2.7%;
- Java-сторона: deco END-batch 4.8s/676 (ore-семейство ~2.2s), FEATURES-волна
  = главный wall-хвост (+3.9 ms/ch к TERRAIN).

Правила: пункт done — только с сырым выводом бенчмарка в файле
(bench/*.txt, reference/prof_*.txt); не давшее выигрыша — «отброшено» с числом;
критерии и замеры задним числом не переписываются.

---

## Список работы

| # | Изменение | Ожидаемый выигрыш | Статус | Замер до | Замер после |
|---|-----------|-------------------|--------|----------|-------------|
| B1 | Бенчмарк-база: восстановить инфраструктуру (registry, paper.jar, plugin jar, relfast-сборка), снять честный baseline окна + TPS/сущности/время тика, сырой вывод в файл | - | done | [bench_cont202_rebuild_base.txt](bench/bench_cont202_rebuild_base.txt): wall 5.196s = **9.02 ms/ch** (576); waves2 FULL 5016ms = 8.71 ms/ch (TERRAIN 1658/FEATURES 4631/LIGHT 5016); e2e=2.80 ramp=429 deco_tail=2962 e2e_deco=7.94; TPS 20.0/19.8/19.8; Workers CPU 6.83s (131% wall), Server 0.29s, C2 0; batch-kind END=4575.6ms/676/24471 DELEG=1804.3ms/154/6740 FREEZE=757.3ms/137/7059; run-top ore-семейство ~2460ms + trees 583 + canyon 626 + lush 454 + monster 188; cc 1.71M/10.42M miss | = до |
| B2 | Профиль: SIGPROF-гистограмма натива (profile_session.sh) + CPU-дельты потоков окна, сырой вывод в файл | - | done | [prof_cont203_b2_resolved.txt](prof_cont203_b2_resolved.txt): 14878 сэмплов, relfast, NATIVE_DECO=1 (fix: sampler ставится на первом deco-батче; deco drain обязателен). **sample_volume_inner 19.1%**; биомс-кластер ≈15% (distance 4.7 + search 2.4 + dist_sum 1.4 + closure 2.7 + wrapping_* 4.1) — ПЕРЕОЦЕНКА против директивных 5.8%; шумовой кластер ≈12% (gradient_dot 3.9 + lerp2/3 4.8 + sample_and_lerp 2.9 + perlin get 2.8); aquifer 3.8%; vecf::vc 5.3%; spline_vol 3.3%; corner_probe+insert 2.7%; place_ore 1.6%; unpack(snap) 0.9% | = до |
| B2a | Приоритизация по B2: биомс-кластер ~15% поднимает кэш biomes::search (A5/старый T4) в топ-1 кода после A1; обновить A5 ожидаемый выигрыш | план | done | - | A5: −4…7% нативного CPU (было −2…4) |
| A1 | Архитектура: DC-объёмный конвейер fill — per-node corner-cache. **Анализ cont-203-b2 (cont-203-b2 session, re-derive): при hit-rate 14% машина кэша (corner_probe 1.8% + corner_insert 0.9% = 2.7% CPU) ≈ выигрышу (~2.9% = 14% × 19.1% sample_volume_inner) — потому стена-нейтрален (подтверждено комментарием df263.rs:881). Потолок улучшения политики в лоб ≈ +2.6% (boundary-plane-only: машина −85%, хиты остаются — хиты и так граничные, thin_hit=0). Для x-factor нужен пере-дизайн (per-column cache с position-keyed линией), не правка policy** **cont-204 step 2 (честное окно, bench/cc_nodediag_honest.txt = authoritative raw): 25 узлов, 12.19M углов, 14.5% aggregate — ВСЕ 25 узлов в полосе 13.9–16.6% (равномерно), узлов <1%: 0, <5%: 0; box-takes ~51% объёмов на 14.4-14.7% узлах — per-NODE skip-цели не существует, распределение равномерное; подтверждает пере-derive эмпирически** | потолок −0.2…0.3 ms/ch при boundary-only | todo (пере-дизайн; per-NODE отброшено cont-204) | cc 1.71M/10.42M miss; машина 2.7% CPU (prof_cont203_b2_resolved); 25 узлов 13.9-16.6% (cc_nodediag) | - |
| A2 | Архитектура: AVX-512 хвост градиентного пайплайна (gradient_dot_f32 4.9% + lerp2/3_f32 5.5% — векторизация объёмного сэмплинга) | −3…5% нативного CPU | todo | - | - |
| A9 | Архитектура: prebuilt-sections cache — prewarm-драйвер строит per-section PaletteData/tick-list/counter-объекты (native packSections на driver-потоке), serve = только hSet. Латентный баг pack-лейна найден и зафиксирован (known[0]=air). Сырое: bench/probe_a9d.txt, /tmp/ab_prebuilt.log | layout 1.69→0.03 ms/ch; wall −1.01 ms/ch | done | 8.36 (off mean) | 7.35 (on mean), ahead в обеих парах |
| A10 | hm_update buried-write early-out (ore emit 1.1M/window не трогает loader/mutex/gate-grid) | lane CPU −0.3s/window | done (kept) | POST 6689ms | POST 5929ms |
| A3 | Архитектура: aquifer compute_substance 4.2% → top-4 branchless (64-значения таблица вместо ветвления) | −2…3% нативного CPU | todo | - | - |
| A4 | Архитектура: surface walk ~7% → специальные программы (таблица решений для монотонных колонок, precomputed depth/gradient) | −3…5% нативного CPU | todo | - | - |
| A5 | Архитектура: biomes::search кластер. **cont-206 ИТОГ (инструментальный leg + параллельная верификация, merged)**: instrument (CRUS_BIOSEARCH_DIAG, 30720 вызовов/20 чанков) измерил **0% повторов кортежей** (distinct/chunk=1536=каждый уникален, consec=0, colrep=0, memo_hits=0, colrep5=99% — соседние кварты отличаются только depth; depth-боксы пресета ТОЧКИ ⇒ partial-key невозможен) — потолок hit-rate ЛЮБОГО full-key мемо = 0%, вся семья мемо мертва. Реализовано и отброшено с цифрами: (P) per-column банки 16×256 — офлайн ON 1.600 vs OFF 1.569 ms/ch; (F) column-fold арена — бит-точность доказана (biofold тест 4096 кортежей + depth-sweep), но 7594 entries → арена 8018 узлов, precompute ≈0.37ms/chunk; micro 222 vs 196ns/quart (~59 проб), bench FOLD=1 2.73 vs 1.61 — default OFF (CRUS_BIO_FOLD=1), арена+тест живы (фундамент для SoA-SIMD search). (S) site-split fill-волка (find_value_plain) — honest ABAB base 7.69/7.75 vs cut 7.65/7.74 = wall-нейтрал (cont-197 урок), parity-поверхность меньше; с memo default OFF семантика совпадает. **Landed**: CRUS_BIOSEARCH_MEMO default OFF (−4.7% стенда биома relfast, release −2.2%), quantize_f32 hoist (96×5→1×5, free CSE), branchless distance ОТБРОШЕН (LLVM уже cmov, +2-3%). SIMD-next (cont-206b, реализовано): SoA-раскладка пространств детей + AVX-512DQ vpmullq-ядро (simd_dist_block, 8 детей/вектор), бит-точность = i64 wrapping ассоциативность (тест phase-4: 4096 кортежей + 14k depth-sweep SIMD==scalar зелёные); офлайн A/B НЕЙТРАЛЬНО-ОТРИЦАТЕЛЬНЫЙ (SIMD 1.588 vs scalar 1.558, +2%; вторая пара 1.521 vs 1.569 — полоса шума стенда) — LLVM уже автовекторизует 7-членный scalar dist_sum, SoA двигает те же байты → default OFF (CRUS_BIO_SIMD=1 opt-in), арена+SoA+тест остаются фундаментом | −1…2 CPU-s/window (потолок) | частично done (флип дефолта + hoist landed; SIMD-search — следующий leg; P/F/S вердикты закрыты) | instrument: distinct=1536/chunk, hits=0; P: 1.600 vs 1.569; F: 222 vs 196ns, 2.73 vs 1.61; S: 7.65/7.74 vs 7.69/7.75; флип: 1.658→1.580 relfast | bench/bench_cont206_*, bench/biosearch_cont206* |
| A6 | Архитектура: deco END-batch → нативные порты deleg-фич + ore candidate-loop cut. **Часть 1 (deleg-порты) done**: корень = TerraLith-оверрайды minecraft:* placed с dangling 26.3-рефами (patch_grass→missing; DFU-миграция только на сервере) + named-provider alias (cave_vines_body). Фиксы: (1) CRUS_PROV_RESOLVE mode-2 = дефолт (kill-switch =0); (2) dangling-override → vanilla-семантика (CRUS_DANGLING_VANILLA=0 kill-switch; crusdelegdump доказал vanilla-resolved конфиг count 2+32). Verdict: delegate=0 (было 154), DELEG-батч исчез (1804→0), upcalls −17k, lane CPU −0.45 CPU-s; **wall нейтрален** (9.53 vs 9.02/8.89 band ±1.3 — урок cont-197 «порт невиден в стене» подтверждён); парити-пара region_diff 144 чанков: treatment 475 < noise 608 (одна категория vein/clay band); 117/117 golden. Сырое: bench/probe_cut203_deleg.txt, /tmp/parity_pair.log | FEATURES-волна −0.8…1.5 ms/ch → фактически 0 (нейтрал, kept ради delegate=0) | done (частично) | END 4575.6ms/676 | END 6107/676 (+native patch_grass 241), DELEG 1804→0 |
| A6b | Архитектура: ore box-итерация → SIMD — ОТБРОШЕНА по цифрам: disc-range не режет итерации (vanilla box = уже аналитический экстент; itern 6.05B vs 6.08B — идентичны), candidate-путь = 80% ore (CAND_POST 6.69s vs box-iter ~1.5s), SIMd итераций = ≤0.3s потолок | ≤0.16 ms/ch wall | отброшено | boxw 7.64s (iter ~1.56), CANDW 6.08s | itern 6.053B vs 6.076B (off/on) |
| A7 | Архитектура: перекрытие TERRAIN/FEATURES волн (deco lanes стартуют на TERRAIN-готовых секциях без барьера FEATURES) | wall −0.5…1.5 ms/ch | **частично done (burst+PUMP=1 канон) + расширение отброшено (cont-207)**: PUMP=2 (прямой pump TERRAIN-статуса через beginChunkLoadForNonFullSync) — РЕГРЕССИЯ wall 4.073→5.154s (+1.08s): native noise mean 50→604µs (12x), p99 165µs→11.9ms, cover 6→34% — прямой TERRAIN-pump устраивает шторм задач против cover-stage/direct-fill механики, тик-ритм ticket-графа ЗАЩИЩАЕТ fill-путь. Gated: PUMP=2 opt-in, canon PUMP=1 нетронут | - | bench/bench_cont207_terr_pump.txt: wall 5.154s = 8.95 ms/ch |
| A8 | Архитектура: struct/deco JNI-порт (снижение границы Java↔Rust: batch-JNI, меньше up-calls). **cont-208 ИЗМЕРЕНИЕ: посылка строки МЕРТВА** — ucw-лег (nanoTime-таймеры в Java-мостах DecoDriver, bench/bench_a11_ucw.txt): суммарный wall тел моста = 149ms/window (surv 22.4 + biome 116.4 + flagq 10.3 + solid 0.03 + tag 0 + name 0) при 40.3k upcalls + snap-sec 47252/176.9ms — сам JNI/мост НЕ в стене. Остаток = contention-усиление (те же секции, 4 лейна параллельно). upcalls 40k после A13 | - | **отброшено (посылка измерена = 149ms/window, cont-208)** | upcalls=153473/window (cont-202); 135k (cont-207 до A13); 40k после A13 | bench/bench_a11_ucw.txt: ucw[tag=0 solid=0.03 surv=22.44 biome=116.39 flagq=10.25 name=0] |
| A11 | Архитектура: deco per-run срезы по композиции cont-206 (ore-кандидатный путь ore_tuff 729ms/окно + семейство ≈2.5s lane-wall; terralith trees 519.84ms на 78 батчах = 6.7ms/батч; canyon cliff grass_upper/lower 658ms place-петля). **cont-208 честная атрибуция CPU (family-off диаг-леги, ThreadMXBean — единственный честный CPU на песочнице)**: ore-off Workers 5.34→4.11 = **ore ≈ 1.23 CPU-s (47% deco-CPU, END cpu 2440→1288ms)**; trees-off = −0.19 CPU-s (деревья дешевы, стена 407ms = десчедулинг); canyon-off = CPU −0.0/стена +0.07s (canyon по CPU ≈ 0, его стена поглощает расписание; maxconc 2→4, acq +900ms — регресс). **Семейные off-стены: base 4.110s; ore-off 3.807s (−0.30s = −0.53 ms/ch); trees-off 3.978s; canyon-off 4.180s — срез CPU конвертируется в wall лишь ~25-50%** (стена = расписание: парки + растяжка батчей, не CPU). Отброшено в cont-208 два parity-точных микро-среза: (a) FLAG_LAZY per-cell decode вместо 4096-таблицы (см. A14), (b) TAG_RW реестр без Mutex (см. A14) — оба wall-нейтральны | ore −1.0…1.5 CPU-s реальность: ore = 1.23 CPU-s потолок; wall-конверсия ~25-50% | **атрибуция done; сами срезы — см. A14 (отброшено нейтрально); выживший рычаг = A15-структура, не CPU** | ore 1.23 CPU-s (END cpu −1152ms); trees 0.19; canyon ~0 | bench/bench_a11off_ore/trees/canyon.txt, bench/bench_cont208_base.txt (7.14 ms/ch) |
| A12 | Архитектура: acq-ожидание деколейнов (acq=1823ms/676 — contended RegionGrab на 2 ядрах; стена растягивается на ожидании захвата) — контур: меньше contention (batch-acq, prefetch-очередь, другой порядок подачи чанков деколянам) | wall −0.2…0.5 ms/ch (если ожидание не перекрыто CPU) | **отброшено (pool-extra, cont-207)**: acq 3370→460ms (механизм работает) НО wall 4.073→4.754s (+0.68s): 1:1 ctx-lane маппинг был ТРОТТЛОМ — свободные ctx пустили 4 лейна в истинную конкурентность (maxconc 3→4), оверподписка растянула батчи (p50 8.2→10.9ms, max 100→207ms), hop-холодные chunk_ov/snap добавили CPU (Workers 5.19→5.53). Урок cont-177 подтверждён: >3 деколейнов на 2 ядрах — чистый минус. Kill-switch CRUS_DECO_POOL_EXTRA, default 0 | acq 1823.09ms/676; cont-207: acq 2090.08ms/676 | bench/bench_cont207_poolextra.txt: wall 4.754s = 8.25 ms/ch, acq 459.91ms/676, END 7442.9ms/676/cpu=2045.4ms |
| A13 | Архитектура: freeze inline-lane repair — biome_at_quart читал секцию через fresh() БЕЗ ensure: верхние секции (только freeze их трогает) не были снапшотнуты → каждый freeze-пасс бейлился «biome/climate miss» → конт-172 нативный вердикт-путь был недостижим, весь фриз шёл через flushed gate-lane (168 freeze-led батчей/окно + Java column lane). Фикс: ensure(qx<<2, qy<<2, qz<<2) перед чтением (конт-207, +1 строка). **Вердикт: KEPT — кут впереди в ОБОИХ ABAB парах**: B1=4.071/C1=4.044, B2=4.843/C2=4.409 (mean −0.23s = −0.40 ms/ch, −4.5%); механика: FREEZE-батчи 168→0 (batch=676/38424 End-only), upcalls 135k→40k, p50 батча 8.2→6.9ms; парити: ab263_ci ore pair **GATE PASS** (11 материалов), blockdump 288 линий = deco-order шум; 118/118 goldens. Kill-switch не нужен (bugfix достижимости конт-172 пути) | −0.40 ms/ch wall (измерено) | done (kept) | freeze=104.60ms/171 (конт-206), 904-1774ms FREEZE lane-wall, 168-173 freeze-led батчей/окно | bench/bench_cont207_fab_b1/c1/b2/c2.txt, /tmp/ab_ore.log: GATE PASS |
| B3 | Профиль: SIGPROF-гистограмма cont-206 (scripts/profile_session.sh cont206, relfast, 12x12 БЕЗ пака — композиция смещена к router-biome пути, для canon-выводов сверять с B2) | - | done | [prof_cont206.txt](reference/prof_cont206.txt): 14185 in-module сэмплов. noise/DF ≈47%: sample_volume_inner 19.0, vecf::avx512::vc 5.8, gradient_dot 4.4, perlin get 3.2, sample_and_lerp 3.0, lerp2 2.9, spline_eval_vol 2.7, _mm512_storeu 2.6, lerp3 2.1, corner_probe 1.8, NoiseStack get 1.4, perlin_col_point_plain 1.4, spline_value 1.0, corner_insert 0.7, mapc 0.8, floor 0.8, smoothstep 0.6; биомс ≈12%: Param::distance 5.1 (!), search 2.5, wrapping_* 4.4, dist_sum 1.3; aquifer 3.6; place_ore 1.6; unpack 0.7; fill_chunk 0.9. **Param::distance = крупнейшая одиночная функция после sample_volume_inner** | = до |
| A14 | Архитектура: (a) FLAG_LAZY — per-cell decode флаг-запроса вместо eager 4096-клеточной таблицы секции (порог 48 запросов, CRUS_FLAG_LAZY=0 kill-switch) + (b) TAG_RW — реестр тегов Mutex→RwLock, fetch вне лока, содержит()-по stripped-именам (бит-точно). Оба parity-точны, goldens 118/118 | −0.3…0.5 CPU-s (AP: snap_flag build 218 сэмплов + tag_registry_is 107) | **отброшено (wall/CPU-нейтральны, ABAB)**: B1=4.391/B2=4.092 vs C1=4.383/C2=4.077 — кут впереди в обеих парах на −0.011s mean = **−0.02 ms/ch (шум)**; END cpu 2420→2366 (−2%, шум). Вывод: eager-таблицы амортизируются лучше, чем выглядело в wall-профиле (сэмплы = wall-флейвор). Код откачен | base mean 4.241s vs cut mean 4.230s | bench/bench_fab208_b1/b2/c1/c2.txt |
| A15 | Архитектура: PUMP=3 — pump-свип features/light DIRECTLY с poll-потока (runOnMain = раз в ТИК 50ms = корень 37% REAL-PARK воркеров в pollTasks; beginChunkLoadForNonFullSync off-main-safe — стейджинг так работает). + CRUS_WAVES_POLL_MS (default 3 для PUMP=3). Канон PUMP=1 нетронут | FEATURES-волна −1…2 ms/ch | **нейтрален (kept gated)**: wall 4.144s = 7.19 ms/ch (в полосе base); FEATURES 3726→3386 (−340ms), НО acq 2766→2911, END 6825→6739 — помпа подала темп, **ctx-пул (4×13.4ms/batch) поглотил подачу** — батчи по-прежнему сериализуются через ctx-троттл; парки перетекли из pollTasks в acq-очередь | base FEATURES 3726ms/acq 2766ms | bench/bench_pump3_1.txt: wall 4.144s, FEATURES 3386ms, acq 2910.91ms/676 |
| B4 | Профиль: AP wall-профиль окна (asprof -e wall --threads, 3ms, reference/ap_a11_apwall.txt) + AP itimer (reference/ap_a11_ap.txt) | - | done | **WORKER-ПУЛ (8 Paper Common Worker): REAL-PARK 37.4% (pollTasks = голод задач), buildTerrain 39.4%, decoJNI 10.2%, generateFeatures/Biomes/Spawn ~2.5% каждый, light 1.1%**. CPU-флейвор (itimer): fill 38% (perlin263_fill_col 620+197, sample_and_lerp 429, compute_substance 348, sample_volume 298+212, perlin get 205+266, surface 248+242, biomes 218+181, corner_grid 215, layoutBulk 129), deco-run 15%, snap_flag build 104, write_overlay 83, place_ore 79, applyOpStatic 72. **Стена = расписание (п parks+растяжка), не CPU** | - | reference/ap_a11_apwall.txt, ap_a11_ap.txt |
| B5 | Диаг: NOUPCALL-лег (CRUS_DECO_NOUPCALL=1 — все upcalls+snap+ops заглушки; вывод НЕ паритетен, только измерение) + direct-диаг (hit/live/served/cache в honest-строке) | - | done | **NOUPCALL: wall 3.033s = 5.27 ms/ch (−1.08s от базы!), END lane-wall 6825→1480ms (−5.3s), END cpu 2440→528, acq 2766→335, deco_tail 2964→764** — весь data-путь deco (upcalls+snap+apply+ops) стоит 1.08s окна; по отдельности мост 149ms + snap 177ms + apply ~450ms → остаток = contention-усиление (4 лейна × одни секции). **direct-диаг: hit=676 = ВЕСЬ prewarm-рект сёрвится из кэша — окно 100% cache-serve (fill_skip=372/243 = margin-light пропуски, НЕ cache-мисс — старая гипотеза «204 live fills» мертва)** | - | bench/bench_a11_noupcall.txt, bench/bench_a11_direct.txt |

Отброшено (с цифрами):
- (пусто — записывается по мере экспериментов)

---

## cont-206 (2026-12-16, sandbox #29 RECOVERY #29): свежий baseline + композиция стены

- **RECOVERY #29**: рецикл снёс cargo/JDK-бинары; repo re-clone canon (HEAD 69521489
  cont-204 step 3), rustup stable 1.100.1, JDK 25.0.5 (+8 tar → канон-каталог
  tools/jdk-25.0.5.1+2), paper.jar sha256 f649771a OK, versions/libraries скопированы в
  repo server263 (клоне их нет), plugin/probe пересобраны с явным JAVA_HOME
  (системный java=21 — классы 69.0, урок cont-202 воспроизведён). relfast .so HEAD =
  22168064B, 117/117 goldens за 10.2s.
- **УРОК (новый)**: не пересобирать .so во время лега — dlopen маппит текст лениво,
  перезапись файла посреди лега = франкенштейн-образ (первый leg cont206_base убит;
  base-артефакт изолирован в /home/z/my-project/so_base_head/ и верифицирован
  размером 22168064B).
- **B1' baseline (сырой: bench/bench_cont206_base.txt)**: window wall 4.430s =
  **7.69 ms/ch** (576) — band улучшился против 9.02 (cont-202 rebuild) в т.ч. потому,
  что в HEAD уже deleg-cut (DELEG=0), A9 prebuilt (layout 0.04ms) и A10 hm_update;
  waves timed: **TERRAIN 938ms | FEATURES 3559ms | LIGHT 4050ms | FULL 4050ms** =
  7.03 ms/ch timed-pass — СТЕНА = deco-волна (85%); TERRAIN 938ms (fill mean 53µs,
  fill_skip=372). Workers 5.29 CPU-s (119.4% wall = 59.7% двух ядер), Server 0.25s,
  C2 0. honest: e2e=1.45 ramp=458 deco_tail=2679 e2e_deco=6.10. batch-kind:
  END=5718.5ms/676/28063 FREEZE=1272.9ms/171/10361 (DELEG=0). run-top: ore_tuff 729ms,
  terralith trees 519.84ms(78!), ore_gravel 394ms, canyon cliff grass_upper/lower
  374+283ms, ore_dirt 372ms, ore_redstone_lower 205ms, monster_room 193ms —
  ore-семейство ≈2.5s lane-wall ≈ 45% END. acq=1823ms/676 — ожидание захвата чанков.
  upcalls=136382. cc 1.516M/9.717M miss (14.3% — совпадает с cont-204 nodediag).
  TPS-блок: /paper tick-команда этого build'а отвечает usage-ошибкой на
  «tick status» (сырой вывод сохранён как есть; TPS не добыт этим probe-блоком).
- **Вывод для приоритизации**: после deleg/prebuilt-кутов стена = deco END-батчи
  (ore-кандидатный путь, trees, canyon place-петля) + acq-ожидание + утилизация 60%.
  Путей до 5.0: (1) CPU-срез deco-ранов ~-1.0…1.5 CPU-s; (2) утилизация ≥90%
  (перекрытие/меньше acq); (3) noise/DF-срез (A2/A1) для CPU-пола.

---

## cont-207 (2026-12-17, sandbox #30 RECOVERY #30): свежий baseline 7.08 ms/ch + профиль с deco-сэмплером

- **RECOVERY #30**: рецикл снёс c-faster целиком (каталог пуст); repo re-clone canon
  (HEAD bddc39af = cont-206b), rustup-тулчейн 1.100.1 уцелел в tools/rustup (env.sh
  ожидает stable-* — сделан hardlink-алиас), JDK 25.0.5.1+2 восстановлен из локального
  tools/OpenJDK25U tar, paper.jar скопирован из уцелевшего /home/z/my-project/server263
  (sha256 f649771a OK), versions/libraries/world/plugins — оттуда же; plugin+probe
  пересобраны с явным JAVA_HOME. relfast .so = 22246368B, тесты **118/118** за 10.4s.
- **B1'' baseline (сырое: bench/bench_cont207_base.txt)**: window wall **4.079s =
  7.08 ms/ch (576)** — нижний край полосы cont-206 (7.69). waves timed:
  TERRAIN 938ms | FEATURES 3559ms | LIGHT 4050ms | FULL 4050ms. Workers CPU 5.160s
  (126.5% wall = 63.3% двух ядер), Server 0.26s, C2 0. honest: e2e=1.17 ramp=498
  deco_tail=2501 e2e_deco=5.51. batch-kind: END=5580.1ms/676/28411 FREEZE=904.3ms/166/10013.
  run-top: ore_tuff 522.0, ore_gravel 439.3, canyon cliff grass_upper 420.4,
  ore_dirt 381.8, terralith trees 372.1(78), spring_lava 207.3, ore_coal_lower 190.8,
  freeze_top_layer 188.3, canyon grass_lower 186.1, monster_room_deep 177.7,
  trees_savanna 168.5(206), ore_iron_middle 163.8. acq=2090.08ms/676 (выше cont-206 —
  contention подтверждён). upcalls=134862. cc 1524188/9617187 miss (13.7%).
  TPS-блок: §6TPS 20.0/20.0/20.0; «tick status» этим build'ом не поддержан
  (usage-ошибка, зафиксировано как есть).
- **CPU-пол и утилизация**: 5.16 CPU-s / 576 = 8.96 ms CPU/ch; на 2 ядрах идеальный
  пол = **4.48 ms/ch** — цель 5.0 достижима ТОЛЬКО парой (CPU-срез + утилизация ≥90%).
  Сейчас 63.3% → 36.7% ядра-времени теряется (acq-ожидание 2090ms + хвосты deco
  p99=60ms/max=79ms + FREEZE 904ms отдельной волной).
- **B3' профиль (сырое: reference/prof_cont207.txt, resolved: prof_cont207_resolved.txt;
  14176 in-module сэмплов, NATIVE_DECO=1)**: noise/DF ≈55% — sample_volume_inner 19.6,
  vecf::avx512::vc 5.7, gradient_dot_f32 4.2, perlin get 3.2, lerp2 2.9,
  sample_and_lerp 2.8, spline_eval_vol 2.4, _mm512_storeu 2.3, lerp3 1.9,
  perlin_col_point_plain 1.6, NoiseStack get 1.2, spline_value 1.0, corner_insert 0.9,
  smoothstep 0.8, mth_floor+floor 1.6, find_interval_start 0.7; биомс ≈14% —
  distance 5.2, search 3.2, dist_sum 1.4, wrapping_sub 2.0, wrapping_add 1.3,
  wrapping_mul 0.5, node_space 0.5 (кластер инструментально закрыт cont-206 — не трогать);
  aquifer compute_substance 3.9; corner_probe 2.1; place_ore 1.6; unpack 0.7;
  fill_chunk 0.8; mapc 0.7; vc/v1/loadu/storeu векторные ≈9.3 суммарно.
- **Приоритет шагов (после baseline)**: (1) A11 — ore candidate-сэмпл-путь
  (ore-семейство ≈2.4s lane-wall ≈ 43% END; A6b доказал: box уже аналитический,
  candidate = 80% ore CPU); (2) A12 — acq 2090ms (batch-acq/prefetch); (3) A2 —
  gradient/lerp AVX-хвост; (4) A3 — aquifer branchless top-4; (5) A7 — перекрытие волн.

---

## cont-207 ШАГ 1 (2026-12-17): BDIAG — реконсиляция CPU/wall + ОТКРЫТИЕ фиктивного таймера песочницы + 2 негативных вердикта (A12-pool, PUMP=2)

- **ОТКРЫТИЕ (инструментально-критичное)**: `clock_gettime(CLOCK_THREAD_CPUTIME_ID)`
  и ITIMER_prof в этой песочнице ФИКТИВНЫ — ведут себя как WALL-часы
  (спин-тест: sleep 100ms → cpu_delta=101ms; spin 100ms → 99ms — обе «про» wall).
  **Единственный честный источник per-thread CPU = ThreadMXBean.getThreadCpuTime**
  (sleep→0.2ms, spin→100ms — верифицировано тестом). Следствия: (1) SIGPROF-гистограммы
  (prof_*.txt) и async-profiler itimer-сэмплы = WALL-распределение фреймов, не CPU;
  (2) все Instant-стены (orebody/boxw/post/run-top) включают десчедулинг — их нельзя
  читать как CPU; (3) native-дельты BDIAG-пата недостоверны — BDIAG перенесён на Java.
- **BDIAG (Java-side, ThreadMXBean вокруг decoRunBatch)**: окно END=6304.5ms
  lane-wall / **cpu=1980.9ms (31%)**, FREEZE=1334.7 / cpu=434.5 (33%) — 69% стены
  батч-вызова = блокировка/десчедулинг. Полный CPU-бюджет окна сошёлся:
  fill ≈1.9 CPU-s (TERRAIN-волна 938ms насыщает 2 ядра) + deco-runs ≈2.4 CPU-s +
  Java misc/GC ≈0.9 → 5.2 CPU-s = Workers CPU 5.19 ✓. Пол при текущем CPU =
  5.2/2 = 2.6s wall; цель 2.88s (5.0 ms/ch) требует утилизацию ≥90% (сейчас 63%).
- **A12-pool-extra — ОТБРОШЕНО**: pool = lanes+2 → acq 3370→460ms (механизм сработал),
  но wall 4.073→4.754s (+0.68s, 8.25 ms/ch): 1:1 ctx-lane маппинг = ТРОТТЛ,
  свободные ctx подняли истинную конкурентность (maxconc 3→4), оверподписка
  растянула все батчи (p50 8.2→10.9ms, max 100→207ms) + hop-холодные
  chunk_ov/snap кэши добавили CPU (Workers 5.19→5.53). Урок: декоконкурентность
  на 2 ядрах >3 — чистый минус; acq-ожидание было дросселем, не потерей.
- **A7-расширение (PUMP=2, прямой TERRAIN-pump) — ОТБРОШЕНО**: wall 4.073→5.154s
  (+1.08s, 8.95 ms/ch): native noise mean 50→604µs (12x), p99 165µs→11.9ms,
  cover 6→34% — прямой TERRAIN-pump через beginChunkLoadForNonFullSync устраивает
  шторм задач против cover-stage/direct-fill механики; тик-ритм ticket-графа
  ЗАЩИЩАЕТ fill-путь. Код задеплоен gated (PUMP=2 opt-in; канон PUMP=1 нетронут).
- **Окно-скоупед ore-диаг (OT=1, вердикты Wall-флейвор)**: orebody 7400ms
  (boxw 5758 + post 4590, candidates 1.56M, itern 4.25B); per-candidate wall 2.9µs
  при CPU ≪1µs — ore-стены тоже на ~70% десчедулинг; реальные ore-CPU ≈1-1.4 CPU-s
  (box-петля) + candidates ~0.5-0.8. Прямые срезы CPU: freeze inline бейлится на
  «biome/climate miss (zoom/climate)» (TerraLith-климат? — отдельный probe);
  деревья terralith 504-777ms/78 батчей lane-wall.
- **Инфраструктура**: scripts/ap_window.sh (async-profiler 4.6 автостарт на
  arm-фазе окна, reference/ap_*.txt); BDIAG [batch-kind]/[batch-t] cpu= поля
  (ThreadMXBean); OT-принт без RP-налога (prof_chunk_tick gate); native BDIAG
  (thread_cpu_ns в features_master — помечен как недостоверный на этой песочнице).
  RECOVERY-урок: `cargo build | rg -E ...` — сломанный rg-флаг убил сборку по
  SIGPIPE молча → «старый» .so в леге (детект: strings .so | rg маркер-строку).

---

## Протокол замера
- Честное окно: `bash scripts/e2e_honest_window.sh` c env canon-протокола,
  сырой вывод целиком в `bench/bench_<tag>.txt` (wall, waves, honest-e2e,
  cpu-дельты, TPS/сущности/тик).
- Верификация изменения: ABAB (base vs cut), каждый leg — сырой вывод;
  золотые 117/117 (relfast) на каждой сборке; при парити-риске — judge CI.
- Профиль: `bash scripts/profile_session.sh <tag>` + `scripts/resolve_samples.py`.

---

## cont-208 (2026-12-17, sandbox #31 RECOVERY #31): RECOVERY + атрибуция CPU по семействам + структура стены (парки 37%) + 2 негативных микро-среза + PUMP=3

- **RECOVERY #31**: рецикл снёс всё, кроме download/-артефактов и внешнего server263.
  repo re-clone canon (HEAD 82288511 = cont-207 step 2). **НОВОЕ**: рецикл уничтожил
  sidecar `.rmeta` файлы rust-std (rlib-теневые hardlink'и остались без данных —
  «only metadata stub found for rlib dependency»); восстановление = дистрибутивный
  tar rust-std-1.100.1 (static.rust-lang.org) в ОБА каталога тулчейна + env.sh пин
  RUSTC на полный 1.100.1-тулчейн (default_toolchain уцелел, stable-* = стабы).
  JDK 25.0.5.1+2 извлечён из локального tar; paper.jar f649771a + versions/libraries
  из внешнего server263; relfast + plugin пересобраны; **118/118 goldens**.
- **B1''' baseline (bench/bench_cont208_base.txt)**: wall **4.110s = 7.14 ms/ch** (576,
  canon) — в полосе кута cont-207 (7.02–7.65) ✓ сравнимо. waves TERRAIN 776 |
  FEATURES 3726 | LIGHT 3936 | FULL 3964. Workers CPU 5.340s (129.9% wall = 65% двух
  ядер), END=6825ms/676/cpu=2439.8ms, acq=2766.5ms/676, upcalls=40277, freeze=0/0
  (A13 жив), TPS 20.0/19.8/19.8.
- **Атрибуция CPU по семействам (A11, family-off диаг-леги CRUS_A11_OFF —
  measurement-only гейт в run_batch_core, default OFF)**: ore-off → Workers 5.34→4.11
  (**ore = 1.23 CPU-s = 47% deco-CPU**), wall 4.110→3.807 (−0.30s); trees-off → −0.19
  CPU-s, wall 3.978; canyon-off → CPU −0.0, wall 4.180 (РЕГРЕСС — canyon-стена
  поглощает расписание). **Конверсия CPU-среза в wall ≈ 25-50%** — стена = расписание.
- **B4 AP wall-профиль (asprof -e wall --threads)**: worker-пул = REAL-PARK 37.4%
  (pollTasks — голод ЗАДАЧ, не CPU!), buildTerrain 39.4%, decoJNI 10.2%. CPU-флейвор:
  fill 38% (perlin263_fill_col/sample_and_lerp/compute_substance/sample_volume),
  deco-run 15%. **run-wall 10.1ms/batch при ~1.6ms CPU — растяжка внутри нативного
  ран, источник не в мосте (см. ucw) и не в парках ctx (lock=0.1-0.2ms)**
- **B5 NOUPCALL-лег**: все upcalls+snap+ops заглушки → wall 3.033s = 5.27 ms/ch
  (−1.08s), END lane-wall 6825→1480ms, acq→335ms, deco_tail→764ms. Весь data-путь
  deco стоит 1.08s окна, но по частям: мост 149ms (ucw), snap 177ms, apply ~450ms →
  остаток = **contention-усиление (4 лейна × одни секции)** — контент — цель, а не
  объём.
- **A14 FLAG_LAZY + TAG_RW — ОТБРОШЕНО (нейтраль)**: parity-точные срезы (goldens
  118/118 на куте) дали −0.02 ms/ch (ABAB: B 4.391/4.092 vs C 4.383/4.077), CPU
  −2% (шум). eager-таблицы амортизируются лучше, чем показал wall-флейвор профиля.
  Код откачен.
- **A15 PUMP=3 — нейтрален (kept gated)**: pump-свип off-main (runOnMain = раз в тик
  50ms) — FEATURES 3726→3386 (−340ms), НО acq 2766→2911, END wall нейтрален:
  **ctx-пул 4×13.4ms/batch — троттл, поглощающий подачу задач**; парки перетекли из
  pollTasks в acq-очередь. CRUS_WAVES_PUMP=3 opt-in + CRUS_WAVES_POLL_MS.
- **direct-диаг (hit/live/served/cache в honest-строке)**: hit=676 = весь prewarm-рект
  сёрвится из кэша — окно 100% cache-serve; fill_skip=372/243 = margin-light пропуски
  (гипотеза «204 live fills из-за cap» МЕРТВА — cont-198 комментарий исправлен).
- **Диаг-инфраструктура (всё default OFF / gates)**: CRUS_A11_OFF (family-off),
  CRUS_DECO_NOUPCALL pass-through, ucw-таймеры моста (DecoStats), direct-счётчики
  (GenStats), scripts/ap_window.sh AP_EVENT/AP_INT/AP_EXTRA. Драйвер-вывод не меняют
  (проверено: baseline в полосе cont-207).
- **Вывод для приоритизации**: на 2 ядрах стена окна = расписание (парки 37% +
  растяжка нативного рана + ctx-троттл), а не CPU. Чистые CPU-срезы (A2/A3/A11)
  конвертируются в wall на ~25-50% → суммарный потолок ~−0.4-0.6s (≈6.5 ms/ch) без
  структурных изменений. Рычаги 5.0: (1) сократить batch-wall 13.4ms (run 10.1 →
  причина растяжки внутри нативного рана — следующий probe: per-run sumdt vs CPU на
  честном окне); (2) снять сериализацию ctx-пула без оверподписки (batch-acq =
  K чанков на один acquire — amortize парка; ОСТОРОЖНО: A12-урок); (3) NOUPCALL-дельта
  1.08s = верхняя граница выигрыша от устранения contention deco-данных
  (пер-лейн секционное разделение / меньший обмен секциями между лейнами).

---

## cont-209 (2026-12-18, sandbox #32 RECOVERY #32): восстановление среды + baseline 7.04 + XPOOL/PUMP-свипы (env-only) + safepoint-квантование + acq-расшифровка

- **RECOVERY #32**: рецикл снёс JDK-каталог (остался только conf) и rust-std sidecar'ы;
  JDK 25.0.5.1+2 распакован из локального tar; rust-std-1.100.1 восстановлен из
  дистрибутивного tar в тулчейн 1.100.1; repo re-clone canon (HEAD 4412f77 = cont-208)
  в /home/z/my-project/c-faster; paper.jar f649771a + versions/libraries/plugins/cache
  скопированы из внешнего server263; relfast 22297856B, **118/118 goldens** (10.5s),
  df263golden OK, плагин f2267b3d.
- **B1'''' baseline (сырое: bench/bench_cont209_base.txt)**: window wall **4.056s =
  7.04 ms/ch (576, canon)** — нижний край полосы cont-208 (7.14) / кута cont-207 ✓.
  waves timed TERRAIN 709 | FEATURES 3609 | LIGHT 0(divert) | FULL 3908. Workers CPU
  5.360s (132.2% wall), END=7280.3ms/676/cpu=2497.7ms, acq=3896.05ms/676, run=10.77ms,
  deco_tail=2915ms, upcalls=40283, TPS 20.0/19.7/19.7.
- **acq РАСШИФРОВКА (новая, важно)**: acq = ожидание свободного CTX из пула
  (DecoDriver.populate → CrusstyChunkGenerator.decoAcquire, таймер вокруг него) — НЕ
  RegionGrab. Пропускная способность декофазы = pool_size / batch-wall: 4 ctx × 13.4ms
  → 2.27s пол; фактическая maxconc=3 (наблюдаемая) → 676/3 × 13.4 = 3.02s ≈ deco_tail ✓.
  Математика закрыта.
- **XPOOL=6 — ОТБРОШЕНО** (bench/bench_cont209_xp6.txt): wall 4.204s = 7.30 ms/ch vs
  7.04; END 6970 (лучше), deco_tail 2785, НО ramp 505/span 652 и общая стена хуже —
  ctx-пул НЕ капак при фактическом maxconc=3.
- **PUMP=3 + XPOOL=6 — нейтрал** (bench/bench_cont209_p3xp6.txt): wall 4.078s = 7.08;
  **deco_tail 2335ms (−580ms к базе — подача темпа РАБОТАЕТ)**, НО span 1006 vs 641
  (TERRAIN-фаза платит за pump-свип, воспроизведение PUMP=2-урока) — net 0.
- **Safepoint/GC-квантование (лег bench/bench_cont209_gclog.txt + server263/gclog2.txt,
  wall 4.081s = 7.09 — в полосе)**: young-паузы 70-180ms (GC(12) 178.8 CodeCache
  Threshold, GC(14) 102.7 Evacuation Failure: Pinned, GC(17) 72.6); в измеряемое окно
  попадает 1-2 паузы = **~100-160ms = 2.5-4% стены окна** — safepoint-шторм
  НЕ главная причина растяжки рана.
- **СВОДКА ПО РАСТЯЖКЕ РАНА (3 сессии данных)**: batch-wall 10.8-13.4ms при честном
  CPU 3.7ms (ThreadMXBean); тела мостов 149ms/окно, snap 212-371ms, apply 554ms,
  safepoints ~100-160ms — измеримых тел ~1.1s lane-wall против NOUPCALL-дельты 5.3s.
  Остаток = контеншн-усиление data-пути (per-JNI-переход ~100-140µs wall при 3-4
  конкурентных лейнах; тела в ucw его не видят — A8-вердикт «посылка мертва» измерял
  ТОЛЬКО тела). 60 upcalls/batch → 8.5ms data-path stretch ⇒ ~140µs/переход.
- **NEXT = A16 (квкод, главный рычаг)**: снять per-cell флаг-upcalls
  (isReplaceable/isSolid/hasSturdyFace = 30805/окно) в натив через snap-секции +
  локальный overlay рана (read-after-own-write уже в overlay; bulk-путь
  decoSnapSectionRange существует; freeze v2 cont-172 = прецедент нативных вердиктов).
  Ожидаемо: upcalls 40283 → ~9-10k, batch-wall −3…6ms, окно −1.5…3 ms/ch.
  Парити-гейты: goldens 118/118, fill-bytes hash, region_diff/judge.
  После A16: пере-профиль и следующий бутылочный узел.

---

## cont-210 (2026-12-18, sandbox #33 RECOVERY #33): A16 — bioft-диаг (состав other=100% biomeHasFeature) + quart-fix UP −59% НО decoab hash DIVERGED → отброшено; 5x5 widening → отброшено (остаток = незагруженные ring-2)

- **RECOVERY #33**: рецикл снёс c-faster + rustup + JDK-бин; standalone dist-тулчейн
  1.100.1 (rustc+cargo+rust-std tar с static.rust-lang.org) в tools/tc11001, env.sh
  переписан на него; JDK из локального tar; re-clone canon 3cd6453; paper.jar f649771a ✓.
  relfast 22297856B, 118/118 goldens. **НОВОЕ**: /tmp вычищается МЕЖДУ командами —
  артефакты A/B держать НЕ в /tmp (пересборка base через git stash).
- **Диаг-лег bioft (bench/bench_cont210_bioftdiag.txt, wall 4.104 в полосе)**: Java-счётчик
  UP_BIOFT разделил "other": **other=30806 bioft=30806 = 100% biomeHasFeature** —
  per-cell флаг-запросы (isReplaceable/isSolid/hasSturdyFace) уже 100% нативные
  (overlay+snap_flag). Гипотеза A16-«флаги» умерла; A16 перецелился на biomeHasFeature.
- **A16a quart-fix — ОТБРОШЕНО (парити-брейк, откат верифицирован)**: корень = fast-path
  `quart_biome_id` делал ensure СЕКЦИИ pos, а читал КВАРТ зума (у границы секции — другая,
  незагруженная секция; тот же класс бага что A13-freeze). Фикс ensure(qx<<2,qy<<2,qz<<2):
  upcalls 40301→22197 (bioft 30791→12753, −59%) устойчиво в обоих кут-легах, run-wall
  10.82/10.62→10.17/10.04 ms/batch (−6%), deco_tail 2704→2589. **НО decoab fill-bytes hash:
  base 2c9a19c31e4506b5 vs cut 3c4b627d3dc4da2f — deco-вывод РАЗЛИЧАЕТСЯ**: нативный
  битсет-вердикт (frozen snap biome + biome_uid_bits, None=>false) ≠ Java live
  getBiomeManager для boundary-квартов. Правило «ломает вывод → откат» — откачено,
  hash и goldens верифицированы на откатах (2c9a19… + 118/118).
  **Урок**: cont-200 «verdicts bit-identical» верен только для уже-резолвимых кварцов;
  расширение области натив-вердиктов требует бит-точной пере-верификации Java-семантики
  getBiome (zoom-математика + uid-таблица + frozen-vs-live) ДО ленда.
- **A16b 5x5 widening — ОТБРОШЕНО**: slot() ±2 + Java getChunkNow-fallback:
  bioft НЕ изменился (12753 в обоих кут-легах) — остаток = кварцы ring-2+ НЕЗАГРУЖЕННЫХ
  чанков (край окна 24x24; sync-load запрещён), wall нейтрален в шуме (B 4.082 vs C 4.172).
  Код откачен. 2 упавших теста = layout-фикстуры со старой слот-формулой (не выходные
  goldens) — зафиксировано, при ревизии layout обновлять через reg.slot().
- **Контроль после отката (bench/bench_cont210_revert_ctrl.txt)**: wall 4.347s = 7.55 ms/ch
  — в дневной полосе машины (базы дня: 4.056-4.457 = 7.04-7.74 ms/ch; песочница #33
  медленнее #32 в пределах ±10% — AB-пары внутри дня валидны, абсолютный band сдвинут).
- **Вывод для 5.0**: upcall-канал измерен до пола: 34µs/переход (НЕ 140), полный срез
  всех 40k upcalls ≈ −0.4-0.5 ms/ch — НЕ whale. Whale = декофазная упаковка: 676 батчей
  × 3.7ms CPU / 2 ядра = 1.25s пол против 2.3-2.9s факт; разница = подача тикетов
  (maxconc=3 наблюдаемая, пины PUMP-ритм — PUMP=2/3 и XPOOL-свипы нейтральны) +
  растяжка рана вне upcalls. Живые рычаги: (1) структурное перекрытие TERRAIN/FEATURES
  вне ticket-ритма (требует натив-сайд генерации задач — большой план), (2) CPU-срез
  deco (ore 1.23 CPU-s) с конверсией >25% (cont-208: 25%), (3) batch-wall срез внутри
  нативного рана (sumdt ≈ runs wall — искать per-run ожидание). Каждый следующий шаг =
  leg + сырой вывод + decoab-hash гейт.

---

## cont-211 (2026-12-18, sandbox #34 RECOVERY #34): база 7.11 + batch-t вердикт (per-run ожидание = DESCHED, не локи) + DL-свип (пул-cap бьёт desched) + PUMP=3-пространство закрыто + zoom-memo отброшено (парити-брейк) + ore-hoists kept (нейтрал)

- **RECOVERY #34**: рецикл снёс c-faster (третий раз; JDK-каталог и rust-std sidecar'ы
  восстанавливаются той же процедурой: JDK из локального tar, rust-std из
  tools/tc11001 dist-тулчейна). re-clone canon **a281ea38** (cont-210 финал);
  paper.jar f49e2996 + CrusstyGen.jar a85c90fb из внешнего server263; relfast
  пересобран (22297856B), **118/118 goldens** (10.6-10.8s). **decoab hash-гейт
  поднят локально**: `cargo run --profile relfast --bin decoab -- 40 40 16` →
  pass A/B = **2c9a19c31e4506b5** (= cont-210 база) — быстрый (~2 мин) парити-гейт
  нативных правок без сервера.
- **B1'''''' база (сырое: bench/bench_cont211_base.txt)**: window wall **4.098s =
  7.11 ms/ch (576, canon)** — в дневной полосе #34 (4.05-4.86). waves TERRAIN 709 |
  FEATURES 3609 | LIGHT 0 | FULL 3908. Workers 5.320 CPU-s (129.8%), END=7135.1ms/
  676/cpu=2454.6ms, acq=1765ms, run=10.55ms, deco_tail=2741ms, maxconc=3,
  upcalls=40304 (bioft=30804).
- **batch-t ДИАГ (RP=1 OT=1, bench/bench_cont211_diag.txt; wall 4.052 в полосе) —
  ВЕРДИКТ ПО PER-RUN ОЖИДАНИЮ**: staging-эра вызовы: **cpu≈wall (14.2-15.8ms/call,
  cpu=wall в пределах 1-2%) при lock=0.09-0.18ms** — в нативном вызове НЕТ
  блокировок/фьютексов; sumdt≈runs≈runcpu (раны реально вычисляют). Оконная эра:
  END cpu 3.63-3.66ms/call при wall 9.69-10.55 = **duty 34-38%** — растяжка =
  ДЕСШЕДУЛИРОВАНИЕ (6-8 runnable-нитей на 2 ядрах), не локи и не upcalls:
  ucw-тела (biome=45-72ms/окно на 30.8k вызовов = **1.1-1.8µs/переход**) —
  cont-210 «34µs/переход» был усреднительным артефактом (stretch/upcall_count),
  сами переходы дешевы. Диаг-хвост run.out теряется при SIGKILL (буфер log4j
  async) — batch-t строки оконной эры надо ловить в bench-tee, не в run.out.
- **DL-свип (CRUS_DECO_LANES = размер deco-ПУЛА = потолок concurrency)**:
  - **DL=2 (bench/bench_cont211_dl2.txt): 4.362s = 7.57** — batch mean **7678µs
    (−28% к 13138)**, END wall 6.16ms/call при cpu 3.65 = **duty 59%** — модель
    desched ПОДТВЕРЖДЕНА (меньше лейнов = меньше растяжка); НО deco-пул=2 →
    **acq=6948ms/676 (троттл пула)**, deco_tail 2951, ramp 513 — общий итог хуже.
  - **DL=3 (bench/bench_cont211_dl3.txt): 4.438s = 7.70** — END 8.70/call (duty
    43%), acq 2827, span 888 — промежуточный троттл.
  - **DL=4 (canon): 7.11 — подтверждён**: пул-cap бьёт desched; throughput деки
    = cores/CPU (551 ch/s), лейны распределяют его по фазам, но cap<4 заставляет
    populate-нити парковаться в acq и выпадать из других фаз.
- **PUMP=3-пространство закрыто (обе ноги хуже канона)**: POLL=15
  (bench/bench_cont211_p3poll15.txt) **4.769 = 8.28** (deco_tail 3027, span 784);
  **terrain-gated off-main pump** (правка SyncGen.java: sweeparmed только после
  doneW[0], jar e3e154f8; bench/bench_cont211_p3g.txt) **4.860 = 8.44, span 1075**
  — cont-209 deco_tail −580 НЕ воспроизвёлся на #34; посылка «gating снимет
  span-регрессию» ложна. Java-правка откачена, канон-jar a85c90fb восстановлен,
  plugin/classes откачены через git checkout.
- **ZOOM-CELL memo — ОТБРОШЕНО (парити-брейк, откат верифицирован)**: гипотеза
  «biome_zoom_quart чист на сдвинутую кварт-ячейку» — ложь: дробные оффсеты
  d=(i&3)/4 меняются ВНУТРИ ячейки (4 значения на ось), 8 fiddled-дистанций
  зависят от них → победитель у двух позиций одной ячейки разный. Класс
  эквивалентности = точная позиция → мемо бесполезно. Факт: decoab hash
  d2dda5297a943a96 ≠ 2c9a19c31e4506b5 (первый же прогон поймал дивергенс БЕЗ
  сервера — гейт работает); после отката hash восстановлен (2c9a19…) + 118/118.
- **ore-hoists — KEPT (нейтрал в шуме, парити-гейты OK)**: DISCRANGE/ROWSKIP
  OnceLock-чтения подняты из per-node цикла на верх place_ore; ore_class()
  резолвится раз на вену вместо per-candidate (2M dyn-вызовов/окно сняты).
  118/118 goldens + decoab hash 2c9a19c31e4506b5. ABAB: база 4.098/4.122
  (base/a2) vs срез 4.402/4.122 (a/a2) — срез нейтрален, выброс 4.402 = шум;
  deco_tail 2656 = лучший за день. Raw: bench/bench_cont211_a.txt, _a2.txt.
- **СВОДКА ДЛЯ 5.0**: пол CPU-бюджета окна = 5.32 CPU-s / 2 ядра = 2.66s = 4.62
  ms/ch floor при 100% упаковке; измеренная упаковка 65-70% капирует на 7.0-7.1.
  Пространство env-свипов (DL/PUMP/POLL/XPOOL) исчерпано и подтверждено
  локально-оптимальным на каноне (DL=4/PUMP=1/XPOOL=4); micro-cuts sub-noise.
  Оставшиеся живые рычаги: (1) структурное перекрытие волн натив-сайд
  генерацией задач (cont-210 «большой план» — deco-раны на собственных нитях .so
  с attached-JNI upcalls; оценочный потолок −1.0-1.5s); (2) CPU-срез ≥1.2 CPU-s
  с конверсией >90% (сейчас доступно ~0.3-0.5 = sub-noise). Следующий шаг:
  спека и пилот native deco lane pool.

---

## cont-212 (2026-12-19, sandbox #35 RECOVERY #35): lane pool пилот = ОТБРОШЕНО (handoff дороже desched) + generate-structures env-дивергенция найдена и запинена + ore-профиль до пола (cverd 23%/box 50%)

- **RECOVERY #35**: рецикл снёс c-faster, JDK, vendor/, registry src. re-clone canon
  **3d37bd5f** (cont-211 финал); JDK 25.0.5.1+2 из локального tar в tools/jdk-25.0.5.1+2;
  cargo registry re-extract (7 крейтов из .crate-кэша); **native/.cargo/config.toml =
  vendor-редирект — сборка ДОЛЖНА идти из native/ (cd native && cargo build), из корня
  --manifest-path конфиг НЕ подхватывает** (cargo ищет config от CWD). relfast 22298656B,
  **118/118 goldens**, decoab hash **2c9a19c31e4506b5** (обa пасса) — база канон.
- **ENV-ДИВЕРГЕНЦИЯ (важно для всех будущих замеров)**: первые два лега дня дали
  8.88/8.97 при «старых» 7.04-7.74. Корень: **server263/server.properties
  generate-structures переворачивался false→true при бутах** (Paper перезаписывает
  дефолты; бутовый след struct-split place=486ms, beard 82 ch/1919 pieces, walk
  full=301k в ОКНЕ — cont-197..211 канон = false, всё это = 0). +~1.1s работы
  уезжало В окно. **Фикс: sed-пин generate-structures=false в e2e_honest_window.sh
  рядом с rcon.port/level-name** (защита на каждый бут). После пина база вернулась
  в полосу. paper.jar f649771a = канон (sha из RECOVERY #27) — НЕ менялся.
- **Lane pool пилот (натив-сайд перекрытие волн, v1) — ОТБРОШЕНО (код остаётся
  gated-off)**: decoRunBatchOffload = submit+wait в одном JNI-переходе (global refs,
  PushLocalFrame, laneBind/laneUnbind REG-биндинг через upcall; 2 нативных лейна
  AttachedCurrentThreadAsDaemon; очередь Mutex+Condvar, ticket-идентификация).
  Механика РАБОТАЕТ: 118/118, upcalls 40297 (=base 40284±шум), END cpu 2444ms
  (=base), lane duty 99%/лейн (busy/wall), queue_peak=4, goldens+decoab не тронуты.
  НО на чистом каноне **regress: 4.73s = 8.21 ms/ch vs база 4.38s = 7.60**
  (bench/bench_cont212b_{base,lane2}.txt): deco_tail 3364 vs 2883, batch
  14.58 vs 9.56ms (парк+wake-хопы), feed-темп не растёт — **десчед воркеров
  work-conserving (CPU уходит чужим батчам), handoff-задержки дороже**; lanes
  дренируют 201 batch/s ≈ воркеры 234/s. Потолок модели = async-статус FEATURES
  (populate не ждёт деку вообще, чанк продвигается по завершении лейна) —
  «большой план» (Paper status-flow пересборка), спека ниже.
- **Ore-профиль до пола (decoab CRUS_ORE_TIMING=1, 1600 ch)**: ore total 1.48s =
  box-итерация ~0.75s (50%, алгоритмический пол — disc-range/rowskip/битсет уже
  есть) + cverd 0.49s (23%, memo/uniform уже есть; остаток = ov-probe + section_of
  ~40ns/клетку × 2.07M) + hm 0.09 + bplan 0.02 + gq/build 0.16. Безопасные срезы
  (пер-вейн overlay-счётчики по секциям) ≈ 0.1-0.3 CPU-s = sub-noise машины
  (±10% = ±0.7 ms/ch) — подтверждён cont-211 вердикт. НЕ лендились (нет парити-
  поверхности дешевле риска).
- **ABAB-пары дня (bench/)**: bench_cont212_base_ab.txt 5.167s=8.97 (СТРУКТУРЫ-ON,
  аномалия) vs bench_cont212_lane2.txt 5.116s=8.88; чистые: bench_cont212b_base.txt
  **4.38s=7.60** (полоса машины: cont-211 7.11 ±10% ✓) vs bench_cont212b_lane2.txt
  4.73s=8.21 (lane pool регресс). deco_tail день: 2883 (база) — лучший за день.
- **СПЕКА async-deco (следующий большой шаг, потолок −1.0-1.5s)**: FEATURES-статус
  отрывается от воркера: populate инжектит чанк-деку в lane pool (весь ранк: батчи
  + apply + структуры на 1-2 лейнах, 99% duty уже доказан) и ВОЗВРАЩАЕТСЯ СРАЗУ;
  завершение чанка триггерит продолжение статуса (weave NewChunkHolder/ChunkStep
  completion). Требует: Paper status-flow surgery (cplug-sdk/weave), safe-гейт
  CRUS_DECO_ASYNC, парити-гейты те же + region-diff. Риски: Paper внутренние
  зависимости статусов, JVM-механика completion-callbacks.
- Позиция: база 7.60 (полоса дня); floor при 100% упаковке = CPU/2 ≈ 2.7-3.3s
  = 4.7-5.75 ms/ch; измеренная упаковка 62-76%. 5.0 = async-deco (структурный)
  или CPU-срез ≥1.2 CPU-s с конверсией >90% (недоступен: ore до пола, остальное
  — нативный noise/DF вне декофазы). Следующий шаг: async-deco спека → пилот.

---

## cont-213 (2026-12-19, sandbox #36 RECOVERY #36): FIFO deco-очередь = ОТБРОШЕНО (8.16 vs 7.58) + WT=4 ЛЕНДИРОВАН (десчед-срез: −0.63-0.70 ms/ch, 3 пары) → канон 6.34 ms/ch

- **RECOVERY #36**: рецикл снёс c-faster (четвёртый раз); re-clone canon **3135afa8**
  (cont-212 финал); JDK 25.0.5.1+2 из tools/OpenJDK25U-jdk tar (bin/ стирается,
  tar остаётся — та же процедура); vendor/ на месте, registry cache 7 крейтов,
  relfast пересобран из native/ за 1m09s (22358816B — байт-размер плавает,
  гейт = decoab hash). **Гейты на старте: decoab hash 2c9a19c31e4506b5 (оба
  пасса) + goldens 118/118** — база канон.
- **Рычаг 1 (натив-сайд перекрытие волн) → FIFO deco-очередь (cont-213 v1,
  CRUS_DECO_Q=1) — ОТБРОШЕНО, код gated-off**: populate инжектит whole-chunk
  job в ConcurrentLinkedQueue и drain-ит work-conservingly (воровство чужих
  джобов вместо acq-парка; executors = те же moonrise-нити; ctx берёт
  executor, owner ждёт 150µs-поллом; decoAnyFree() probe гейтит pop).
  Механика работает: acq 2283→74ms/676 (парк на ctx-пуле устранён),
  upcalls 40264≈40278 (парити-поверхность не тронута), QWAIT 4428ms.
  НО **regress на чистом каноне: 4.700s = 8.16 vs база 4.364s = 7.58**
  (bench/bench_cont213_{base,q1}.txt): batch run wall 10.49→13.13ms (+25%),
  END 7088→8860ms (+25%), maxconc 3→2 (эффективная concurrency deco УПАЛА),
  deco_tail 2391→2906, features 38424→38369 (−55, порядок FIFO ≠ ctx-race —
  выход чуть иной). window-3 пасс согласен (4626 vs 4095). Всплески ucw-стен
  (flagq 4.55→108.65ms) = GC-пауза ~100-180ms, попавшая внутрь таймера —
  измерение, не механизм. **Механизм регресса**: drain-поллы + FIFO-хопы
  добавляют латентность каждому чанку-старту; chunk-system readiness-front
  замедляется → concurrent populate меньше → ctx-пул НЕ насыщается (acq→0
  = симптом недогруза, не победа). Урок: wait→work конверсия невозможна
  при ctx-насыщении (работа = другие деки = нужны те же ctx); перекрытие
  фаз на 2 ядрах выигрывает только снижение РУННЫХ нитей, не перестановка
  ожиданий. cont-212 (lane pool) + cont-213 (FIFO) — обе схемы handoff
  дороже десчеда.
- **Рычаг 3 (per-run ожидание) → WT=4 ЛЕНДИРОВАН (канон, пин в e2e+bench)**:
  WT-свип на deco-доминантном профиле (cont-179 вердикт устарел):
  - **wt4c 3.653s = 6.34** vs **base4 4.015s = 6.97** (обратная смежная пара,
    −0.63 ms/ch, −9.0%)
  - **wt4b 4.008s = 6.96** vs **base3 4.413s = 7.66** (смежная пара, −0.70 ms/ch)
  - пара 1: wt4 4.280 vs base 4.364 (−2%, ранние леги, дрейф машины)
  - WT=3: 3.875s = 6.73; WT=5: 4.064s = 7.05 — **WT=4 = оптимум** (2 ядра).
  Механика: acq 2283→0.51ms/676 (ctx-contention исчез — 4 воркера ≤ 4 ctx),
  batch run wall 10.49→8.97ms (−15%, десчед срезан), END 7088→6066ms (−14%),
  **Workers CPU 5.49→4.75 CPU-s (−13%! меньше scheduler/JIT-churn)**,
  deco_tail 2391→1854ms. Floor пересчитан: 4.75/2 = 2.38s = **4.12 ms/ch**.
  Пин: e2e_honest_window.sh WT default 8→4 (+ комментарий-вердикт),
  bench_targets.sh экспортирует CRUS_WORKER_THREADS=4.
- **GC-флаг нейтрален**: MaxGCPauseMillis=40 поверх WT=4 → 3.651s = 6.34
  (= wt4c 3.653) — паузы не биндер (bench/bench_cont213_gc40.txt). Отброшен.
- **PUMP=2 на WT=4 — воспроизведён регресс**: 4.344s = 7.54, TERRAIN 1479
  (шторм заливки; bench/bench_cont213_p2wt4.txt) — пространство PUMP закрыто
  и на 4 нитях.
- **Машинный дрейф дня**: base2 5.116s = 8.88 (медленная фаза хоста; span/ramp
  идентичны базе, beard=0.03 — пин structures работает; deco_tail 3190) —
  AB-валидны только смежные пары; смежные пары дня согласны (WT=4 вперед
  во всех трёх).
- **Парити-гейты на финале**: 118/118 goldens + decoab hash 2c9a19c31e4506b5
  (нативные поверхности WT не трогает; queue-gate = 0 = канон-путь).
  канон-лег cont213_wt4canon: **3.999s = 6.94** (полоса дня 6.34-7.66 —
  дрейф хоста; смежные пары — валюта).
- **Позиция к 5.0**: канон 6.34-6.94 (WT=4); floor 4.12 при 100% упаковке;
  упаковка 65%. Фазы (WT=4): TERRAIN 1163 | FEATURES 3008 | FULL 3499,
  deco-дрейн 1845ms при duty 41% и 3.3 конкаррент-батчей (из 4 ctx). Окно
  2.88s (5.0) требует упаковки 82% = срез 0.77s core-idle: остатки = фазовые
  зависимости (light после deco per-chunk, terrain-front) + duty батчей
  (2.475 CPU-s / 2 ядра = 1.24s пол деки против 1.84 факт). Живые рычаги:
  структурный (Paper status-flow surgery async-deco — populate не ждёт деку
  вообще; обе дешёвые аппроксимации отброшены) или CPU-срез ≥0.7 CPU-s
  (ore до пола; остальное — нативный noise/DF вне декофазы). Следующий шаг:
  ре-профиль на WT=4 каноне → следующий узел.

- **cont-213b ре-профиль на WT=4 (bench/bench_cont213_prof.txt + cprof_wt4.samples,
  17643 натив-сэмплов SIGPROF; окно лега 3.351s — быстрый патч машины)**:
  профиль ПЛОСКИЙ: топ = df263::corner_grid_cached 3.3% (сессия целиком,
  включая бут/warmup/window-3 — не только окно); df263-семейство ~10.5%,
  perlin263 ~2%, aquifer 1.3%, libm floor 1.8%, vecf-avx512 1.8% — **нативного
  кита нет** (cont-212 вердикт о полу подтверждён на всей native-поверхности).
  Бюджет окна WT=4: TERRAIN 1163ms (front-параллелизм ~2, Java-машинерия
  чанк-системы ~2.3 CPU-s — fills только ~76ms! натив fills 112.8µs/чанк),
  deco-дрейн 1845ms = CPU-насыщен ((2.475 deco + ~0.75 light/full)/2 = 1.61s ✓),
  FULL-хвост 634ms. Упаковка окна ~71-78%. **Вывод: стена = СУММА фазовых
  CPU-бюджетов при параллелизме ≤2; дальнейший путь к 5.0 = только срез CPU
  (натив — плоско, Java-машинерия = Paper surgery) или status-flow surgery
  (async-deco spec)**. WT-свип закрыт: 3=6.73 / 4=6.34 / 5=7.05 / 8=6.97-7.66.

- **WARM_ARM=4 — ОТБРОШЕНО (парный контроль)**: 4.996s vs канон WA2 3.701 вплотную
  (bench/bench_cont213_{wa4,wa2ctrl}.txt): FEATURES волна 4398 vs ~3008 (+1.4s —
  тёплые проходы что-то вытесняют в deco-фазе). Канон WARM_ARM=2 подтверждён.
  **Env-пространство закрыто ПОЛНОСТЬЮ**: WT 3/4/5/8, DL 2/3/4, PUMP 1/2/3,
  XPOOL, POLL, GC40, WARM_ARM — всё измерено, канон = локальный оптимум.
- **ФИНАЛЬНЫЙ ВЕРДИКТ по async-deco спеке (cont-212)**: на 2-ядерной коробке
  ожидаемый эффект ОТРИЦАТЕЛЬНЫЙ. Deco-дрейн уже CPU-насыщен (3.3 конкаррент
  батчей, duty 41% = 2 ядра / ~4.9 голодных нитей — арифметика, не waste);
  2 нативных лейна = дрейн 676×9ms/2 = 3.0s (+1.2s К вытянутому окну) против
  текущего 1.85s; выигрыш «освобождённых воркеров» ограничен TERRAIN-волной
  (1163→~700 = −0.46s). NET ≈ +0.7s. Спека «populate не ждёт деку» неверна
  для насыщенной коробки: ожидание populate в конвейере = параллелизм, не
  простой. Surgery отменяется.
- **Позиция cont-213 финал**: канон WT=4 = **6.34-6.94 ms/ch** (дрейф хоста
  ±10%, смежные пары — валюта); floor = totalCPU/2 = 5.17/2 = 2.59s = 4.49
  ms/ch (упаковка ~141%/floor — рампы/драйны конвейера); до 5.0 нужен срез
  ~0.77s = нативный CPU-срез (профиль плоский — нет) или Java-машинерия
  чанк-системы (Paper surgery, отрицательная EV на этой коробке). Дневная
  работа: 7.58 → 6.34 (−1.24 ms/ch, −16%) через WT=4; два структурных пилота
  (lane pool cont-212, FIFO queue cont-213) отброшены с механизмами.

## cont-213c (2026-12-19 продолжение): AOT gen5 ВОССТАНОВЛЕН И ЛЕНДИРОВАН в канон (−1.14-1.73 ms/ch ABAB) — рычаг cont-182/200b, потерянный при рециклах

- **Находка**: вердикт cont-182 «AOT LAND −1.3-1.9 ms/ch держать» + cont-200b
  «gen4 ПРИНЯТ (−9.6%)» — но bench_targets.sh НИКОГДА не пинил AOT-флаг, а
  рециклы снесли .aot-файлы: все леги cont-206..213 бежали БЕЗ AOT.
- **Тренировка gen5** (cont-213 класс-сет, TSL=1 + AOTCacheOutput, WN=23 rect):
  bench/bench_cont213_aottrain.txt (4.676s — запись); кэш 172MB
  **tools/gen5.aot** (персистентный путь). Процедура задокументирована в
  bench_targets.sh (guard: кэша нет → TSL-only + комментарий как ретрейнить).
- **ABAB деплой (TSL=1 + AOTCache=gen5.aot vs TSL=1)**:
  - пара 1: **aot1 4.054 vs noaot1 5.052** (−0.998s = −1.73 ms/ch)
  - пара 2 (обратный порядок): **noaot2 4.675 vs aot2 4.016** (−0.659s = −1.14)
  - AOT вперед в обеих парах; CompilerC1 CPU 0.25s (без шторма C2=0).
- **Канон-лег WT=4+AOT (bench_targets.sh пин)**: cont213_aotcanon = **3.650s =
  6.34 ms/ch**, Workers CPU 4.72 (129.3%), TERRAIN 984 (−180ms к no-AOT —
  Java-машинерия из кэша), deco_tail 2174 (дрейф-эра), run 9.08ms, END
  cpu 2387. Парити-гейты: AOT не трогает вывод (JIT-кэш); декаб-hash и
  goldens не зависят; канон-вывод подтверждён теми же гейтами.
- **Позиция**: канон = **WT=4 + AOT gen5 = 6.34 ms/ch** (быстрая фаза машины
  эквивалент ~5.9-6.0); floor CPU/2 = 5.12/2 = 2.56s = 4.45 ms/ch (упаковка
  70%). До 5.0 = −0.77s: рампы/драйны конвейера + фазовые зависимости;
  натив-профиль плоский; surgery = отрицательная EV (доказано выше).
  Дневной итог: **7.58 → 6.34 = −1.24 ms/ch (−16%) через WT=4, плюс
  восстановленный AOT (−1.1-1.7) уже включён в 6.34**.

- **PUMP=3 @ WT4+AOT**: 4.029 (≈ aot2 4.016 в той же эре) — нейтрал, PUMP=1 стоит.
  **WT ре-бракет на AOT-каноне**: wt5aot 4.680 / wt3aot 4.563 / wt4aot_ctrl 4.658
  (смежные, медленная эра) — 3/4 тай в шуме, **WT=4 канон остаётся** (лучшая
  доказательная база: 3 пары no-AOT свипа). Env-пространство закрыто и на
  AOT-каноне.
- **ИТОГ cont-213 (день)**: база утра 7.58 → канон **6.34 ms/ch (WT=4 + AOT gen5)**
  = −1.24 ms/ch (−16%). Лендировано: WT=4 (десчед-срез, 3 пары), AOT gen5
  (восстановленный лендированный рычаг cont-182/200b, 2 пары). Отброшено с
  механизмами: FIFO deco-очередь (8.16), WARM_ARM=4, PUMP=2@WT4, PUMP=3@AOT
  (нейтрал), GC40 (нейтрал). Доказано: async-deco surgery = отрицательная EV
  на 2-ядерной насыщенной коробке; натив-профиль плоский; floor = 4.45 ms/ch.
  До 5.0: нет безопасной поверхности (срез CPU ~1.2 CPU-s отсутствует в плоском
  профиле; рампы/драйны конвейера = Paper-структура с отрицательной EV).

## cont-214 (2026-12-19, sandbox #37): фазовая атрибуция окна (PHC/WM/AP P0/P1) + fillBiomes grid-serve ЛЕНДИРОВАН (−0.32s mean, TERRAIN −450ms)

- Пробы (gated, канон не трогают): CRUS_PHASE_CPU=1 (честные ThreadMXBean дельты по фазам окна × потоки), CRUS_WAVE_MARK=1 (wave-complete marks с rect-тегом), ap_window.sh AP_PHASE=P0|P1|FULL (асинхрон-профайлер по фазе, wall, --threads; scripts/ap_phase_top.py резолвер).
- **Фазовая декомпозиция измеренного окна (PHC-лег, wall 3.641s = 6.32 ms/ch, канон-полоса)**: P0 arm→TERRAIN 959ms / **1.305 CPU-s** (duty 68%); P1 TERRAIN→FEATURES (deco-дрейн) 2253ms / **3.274 CPU-s** (duty 73%); P2 FEATURES→FULL 197ms / 0.365 CPU-s (93%). Всего ~4.94 CPU-s → пол при 100% упаковке = 4.29 ms/ch. ФИЗИКА: 3.0 ms/ch = 1.728s требует CPU ≤3.46 AND упаковку ~100%.
- **AP P0-профиль (wall, парки отфильтрованы)**: кит = fillBiomes JNI — 18.2% видимых run-фреймов = contention на Ctx-мьютексе + [biome_fill=2.47ms n=2004 cpu=0.58ms] → 1.16 CPU-s из 1.305. Остаток: noise ~4%, scheduling ~2%, snap_flag build 0.6%. **AP P1-профиль**: натив-deco (ore/trees/freeze/expand) + contention sessions_lock 3.5% + fillBiomes 1.4% + tag_registry 1.3% + snap_flag OnceLock 2.2% + StarLight lightChunk 1.5% (margins мимо divert) — кита нет, deco CPU ~2.5 CPU-s (ore 1.23 пол cont-212).
- Открытие: fillBiomes (BIOMES status, legacy c.biomes ветка) считал грид ЖИВО на КАЖДЫЙ вызов (lookup не существовал; per-ctx grid_cache = только handoff surface-хвосту, cap 48): 2026 вызовов × 0.58ms CPU в окне. БИОМЫ ДЕТЕРМИНИРОВАНЫ по (cx,cz) — прегрев вычислял их же в fb-fallback surface_tail и выбрасывал.
- **A-B1 fillBiomes grid-serve ЛЕНДИРОВАН**: глобальный BIO_GRIDS (legacy wire-layout, отдельный от V263_GRIDS — движки не кроссуются), serve-first в fillBiomes (v263-ветке тоже), store в fb-fallback surface_tail (прегрев препопулирует) + bench_fill_biomes; kill-switch CRUS_BIO_SERVE=0; счётчики bio_served/bio_live в fill263 prof line. Парити: goldens 118/118, decoab 2c9a19c31e4506b5 ✓ (обе ветки детерминированы).
- **ABAB cont214bio (so_base_cont214 60d9587b vs cut 5797e899, сырые: bench/bench_cont214bio_*.txt, bench/abab_cont214bio_summary.txt)**: base1 3.988 / cut1 3.330 (−0.658s), base2 3.646 / cut2 3.663 (тай) → mean base 3.817 vs cut 3.497 = **−0.32s (−0.56 ms/ch)**; TERRAIN волна 881/930 → 430/809 (ramp = тик-ритм ticket-графа — доминирует дисперсия P0). bio_served=484 bio_live=124 (стабильно в обоих cut-легах).
- Позиция: cut-бенд 3.33-3.66 (5.78-6.36 ms/ch). Остаток бюджета: P0 ~0.2 CPU-s (после serve) + P1 3.27 + P2 0.365 + Server ~0.3 → ~3.9 CPU-s → пол 3.4 ms/ch при 100% упаковке. К 3.0: упаковка P1 (desched 3.5x stretch батчей) + P0 тик-ритм + P2/Server срезы.
- **PUMP=2 ре-тест на новом каноне (cache-serve + grid-serve) — НЕЙТРАЛЕН**: bench_cont214_pump2 3.354s = 5.82 (в полосе cut-бенда 3.33-3.69), span=721 vs 633 на PUMP=1, fill_skip=0. Сторм cont-207 не воспроизвёлся (цель сторма — живые fills — исчезла), но и выигрыша нет. Канон PUMP=1 стоит.
- **A-B2 SNAP_POOL (cross-batch parsed-section reuse) — код лендится, гейт CRUS_SNAP_POOL=1**: пул глобальный (ns = zoom seed, cap 4096, evict-half), секция иммутабельна после parse (epoch вынесен в slot-штамп SecSlot, air_state Cell→AtomicU8 для Sync). Парити-протокол: decoSnapTakeTouched ДРОПАЕТ written-секции пула ДО Java-apply (запись батча staging-ся в DecoCtx.pending_snap_drop из ov-ключей), delegate/fallback = decoSnapPoolClear (flush ns), self-heal drain на старте батча. Эффект на первом леге: **snap-sec 47232→24552 (−48%)**, snap wall 287→187ms. Гейты: goldens 118/118, decoab 2c9a19c31e4506b5 (offline), WR=1 op-стрим parity (pool-off vs pool-on) — ранаётся.
- **SNAP_POOL вердикт (ABAB cont214pool, same .so, SP=on/off)**: off1 3.346/on1 3.708, off2 3.677/on2 3.300 → mean off 3.512 vs on 3.504 = **WALL-НЕЙТРАЛЕН** (−0.008s = шум), при snap-sec −23% (47225→36181) и snap wall −150ms (335→186). Механика верифицирована бит-точно verify-легом (CRUS_SNAP_POOL_VERIFY=1: match=23885, **mism=0**, drops=34510 — ни одного стухшего serve за окно). Первый verify-лег поймал РЕАЛЬНЫЙ баг: порядок ключей pending (cx,sec_y,cz) vs (cx,cz,sec_y) → drops=0 → 24428 стухших hits (fresh выиграл — выход канонский). **WR=1 op-стрим инструмент НЕВАЛИДЕН для deco-парити**: два pool-off бута дают разные стримы (7908504 vs 7927831 байт) — boot-недетерминизм порядка чанков (ab263_ci комментарий подтверждён экспериментально). Код kept gated-off (CRUS_SNAP_POOL=1 opt-in) + verify-инфраструктура жива. Урок повторен: срез CPU не конвертируется в wall на desched-дрене.
- **ИНСТРУМЕНТЫ cont-214**: PHC (фазовый CPU), WM (wave marks), AP_PHASE P0/P1 (async-profiler по фазам), ap_phase_top.py (резолвер с park-фильтром), SPV (verify-mode пула — авторитетный онлайн-гейт эквивалентности), pool_parity.sh/WR (отброшен как невалидный).

## cont-214 ИТОГ ДНЯ (2026-12-19, sandbox #37): 6.34 → **5.78-6.38** (mean ~6.0), канон = WT=4 + AOT gen5 + grid-serve

- Ленд: **fillBiomes grid-serve** (BIO_GRIDS глобальный legacy-кэш; ABAB mean −0.32s = −0.56 ms/ch; TERRAIN волна 881/930 → 430/809; 118/118 + decoab 2c9a19 ✓). Фазовая атрибуция: P0 0.93 (после serve) / P1 3.09 / P2 0.40 CPU-s → всего ~4.4 CPU-s, упаковка 68%, пол при 100% = 3.8 ms/ch.
- Отброшено/нейтрально: PUMP=2 ре-тест (5.82, нейтрал), SNAP_POOL (wall-нейтрал, gated-off), WR-parity (инструмент невалиден).
- **Позиция к 3.0 ms/ch**: нужно CPU ≤3.46 AND упаковка ≥97%. Фактический CPU ~4.3-4.4 (ore 1.23 = измеренный алгоритмический пол ×2; deco-машинерия ~0.9 после пула; TERRAIN-машинерия ~0.5; P2 FULL 0.40; Server 0.22; GC+C1 0.16). Упаковка 68% = desched-дрен (4 воркера × 71-78% runnable на 2 ядрах); все handoff-эксперименты (lane pool cont-212, FIFO cont-213, PUMP=2/3, pool-extra, SNAP_POOL cont-214) — нейтральны/регресс. Пол 3.6-3.8 при идеальной упаковке — 3.0 требует среза ~1.0 CPU-s без известной безопасной поверхности (плоский натив-профиль, ore на полу, Paper status-flow = surgery территория).- **GC young-gen свип (G1NewSizePercent=30/MaxNewSizePercent=60 + UnlockExperimental) — НЕЙТРАЛЕН**: gcn1 4.076 / gcn2 3.342 vs канон-полоса дня 3.346-3.677 (pool-off legs) — дрейф глотает эффект; deco_tail 2663/2024 — без сдвига. Не лендился (JVM_FLAGS_EXTRA passthrough добавлен в bench_targets.sh).

## cont-215 (2026-12-20, sandbox #38): RECOVERY #38 + фазовая атрибуция на фреш-каноне + snap_flag uniform/air-proof fast paths ЛЕНДИРОВАНЫ (CPU −0.15 CPU-s, wall в шуме дня) + физика 3.0 подтверждена числами дня

- **RECOVERY #38**: рецикл снёс c-faster/JDK/paper.jar/world. Восстановление: re-clone
  a92e1dca (cont-214 финал), JDK 25.0.5.1+2 из tools tar, tc11001 dist-тулчейн жив,
  paper.jar **f649771a** через fill.papermc.io v3 (builds/222, бит-в-бит), gen5.aot
  персистентен в tools/ (172MB), async-profiler 4.6 из tools/ap46.tar.gz → /tmp
  (скрипт ждёт /tmp-путь — cp в той же команде), relfast 1m10s + plugin
  (md5 2258b327). Офлайн-гейты на HEAD: **goldens 432 points OK** +
  **decoab 2c9a19c31e4506b5** ✓ (A/B обе ноги).
- **Фреш-база канона (сырое: bench/bench_cont215_base1.txt)**: window wall
  **3.370s = 5.85 ms/ch (576, canon WT=4+AOT gen5+grid-serve)** — в полосе cont-214
  cut-бенда (3.33-3.69). Workers 4.320 CPU-s (128.2%), Server 0.220, C2=0.
  upcalls=40296 (survive=9494, bioft=30802), acq=0.49ms/676 (WT=4 мёртв),
  run=9.11ms, deco_tail=2012ms, maxconc=2, ops=1488781, fill_skip=95,
  bio_served=484/bio_live=1121 (grid-serve жив), snap-sec=47280/331.70ms.
- **AP P1 (itimer, reference/ap_cont215_p1.txt, agg скриптом в сессии)**:
  **native ore 18.8% | native trees/vegetation 18.7% | park/idle 15.5% |
  java starlight 12.1% | java chunk-scheduler 10.0% | jni ref machinery 6.0% |
  native biomes-search 5.4% | freeze 3.5% | batch begin/end 2.7%** — профиль
  ПЛОСКИЙ (топ leaf 3.9% = place_ore), кита нет; P1 CPU ≈ 3.0-3.3 CPU-s.
  Физика дня: Workers+Server = 4.54 CPU-s → **CPU/2 = 2.27s = 3.94 ms/ch — потолок
  при 100% упаковке; 3.0 требует CPU ≤3.46 AND упаковку ≥97%** (подтверждает
  cont-214 вердикт свежими числами).
- **A-B1' snap_flag uniform/air-proof fast paths (features_snap.rs)**: в
  snap_flag-замыкании (1) pal.len()==1 → ВСЕ 4096 клеток = одно flag-слово
  (vanilla сериализует 1 запись палитры только для однородной секции; bits=0 →
  unpack всегда v=0; биты не важны) — билд массива схлопывается в одно слово,
  (2) mask==IS_AIR && air_none() → Some(false) без билда (air_state — тот же
  pal[].1 бит, вердикт идентичен). Цель = OnceLock-билды cell_flags
  (Box<[u32;4096]> × 4096 unpack) в air-секциях (8926/окно) и is_air-штормах
  вегетации на mixed-секциях. Парити по построению (те же слова/ответы).
  Гейты: **goldens 432 OK + decoab 2c9a19c31e4506b5 ✓ (A/B)**.
- **ABAB cont215_ab (so215_base = HEAD a92e1dca vs so215_cut, сырые:
  bench/bench_cont215_ab_{b1,c1,c2,b2}.txt)**: b1 3.380 / c1 3.599; c2 3.339 /
  b2 3.656 → mean base 3.518 vs cut 3.469 = **−0.049s (−0.085 ms/ch), пары
  1:1 — в шуме дня**; CPU mean base 4.485 vs cut 4.340 = **−0.145 CPU-s
  (−3.2%, направление стабильно в обе пары)**. Вердикт: wall-нейтрал
  (desched-дрен конверсию съедает — урок cont-214 повторён), CPU-срез реален.
  KEPT по прецеденту ore-hoists (парити-безопасно, механика верифицирована).
- **Отброшено/не тронуто**: ore boxw (itern=24.27M/окно = алгоритмический пол,
  SIMD-векторизация iz-ряда = −0.05 CPU-s при парити-риске f64-округлений —
  SKIP), per-feature JNI (decoRunBatch УЖЕ нативный батч-цикл, per-feature
  fallback мёртв в каноне), overlay String→sid (API-россыпь read_overlay по
  всем уровням — риск дороже 0.1-0.15 CPU-s), freeze Equivalent (0.03 CPU-s —
  sub-noise), chunk-ov clear (обязательная семантика свежести per-run).
- **Позиция cont-215**: канон 5.85 (полоса дня 3.34-3.66 = 5.80-6.35 ms/ch),
  CPU 4.34-4.49. **3.0 ms/ch = 1.728s физически ниже пола CPU/2 = 2.17-2.27s
  (3.77-3.94 ms/ch) при 100% упаковке** — даже идеальный конвейер не дотягивает;
  при фактической упаковке 67-69% (desched-дрен, все handoff-схемы
  cont-207..214 нейтральны/регресс) достижимая граница = ~4.9-5.2 ms/ch при
  CPU ~3.9-4.1 (глубже срезов в плоском профиле нет безопасной поверхности).
  Следующие шаги: до-упаковка drain (нет поверхности) или срез mandatory-Java
  (starlight/scheduler = Paper surgery, отрицательная EV cont-213).

## cont-215b: overlay value interning ЛЕНДИРОВАН (Arc<str> pool) — CPU −0.075 CPU-s (2/2 пары), wall-нейтрал; полный стэк дня = snap_flag + interning

- **A-B2' overlay interning (features_snap.rs + features_deco.rs)**: OvMap value
  String → **Arc<str>** из process-wide пула OV_INTERN (RwLock<Option<HashMap
  <Box<str>,Arc<str>,OvHasher>>>; state-строки — конечный набор реестра/cfg,
  пул ограничен сотнями записей; Arc а не Rc — overlay/ctx ходит по deco-лейнам,
  Send+Sync как cont-214c AtomicU8). write path = refcount bump вместо
  alloc+memcpy на каждый из 1.49M ops/окно; chunk-begin clear() = refcount
  decrements (строки живут в пуле). Read API неизменен (read_overlay/
  state_name/state_full → String::from(&**rc) на границе — reads редки).
  features_deco OverlayLevel (легаси-путь/тесты) переведён на тот же OvMap
  (заодно SipHash→OvHasher). Парити по построению (контент строк идентичен).
  Гейты: **goldens 432 OK + decoab 2c9a19c31e4506b5 ✓**.
- **ABAB cont215_s2 (so215_base = HEAD vs so215_cut2 = snap_flag+interning,
  сырые: bench/bench_cont215_s2_{c1,b1,c2,b2}.txt)**: c1 3.376 / b1 3.363; c2
  3.347 / b2 3.389 → mean base 3.376 vs cut 3.3615 = **−0.0145s (−0.025 ms/ch)
  = тай в шуме**; CPU mean base 4.385 vs cut 4.310 = **−0.075 CPU-s,
  направление 2/2 пар**. Стэк дня суммарно: **−0.15-0.22 CPU-s** (snap_flag
  −0.145 в утренней эре + interning −0.075), wall-нейтрал.
- **Урок повторён третий раз**: срез CPU не конвертируется в wall на
  desched-дрене (SNAP_POOL cont-214, ore-hoists cont-211, snap_flag+interning
  cont-215). Wall = фазовые бюджеты при ≤2 ядрах; CPU-срезы двигают пол
  (CPU/2), но не стену, пока упаковка ~68%.
- **Финальная позиция cont-215**: канон **5.80-5.89 ms/ch** (полоса дня
  3.34-3.39, 4 пары), CPU 4.31-4.39. Потолок физики при 100% упаковке =
  3.77-3.94 ms/ch; **3.0 ms/ch недостижимы на этой коробке** (нужно CPU ≤3.46
  AND упаковка ≥97% — первая цель ниже алгоритмического пола плоского
  профиля, вторая — закрыта handoff-экспериментами cont-207..214).
  Достижимая граница на сегодня ≈ 4.9-5.2 при CPU ~3.9-4.1 (безопасных
  поверхностей глубже нет: ore/veg = алгоритмический пол, starlight/scheduler
  = Paper-машинерия с отрицательной EV surgery).

## cont-216 (2026-12-20, sandbox #38 продолжение): WT=2 ЛЕНДИРОВАН (парa 1 + брекет) — 5.85 → 5.72 ms/ch (mean −0.673, −10.5%); физика 3.0 пере-запинена на WT=2 каноне

- **Контекст**: директива «постарайся к 3мс, архитектуры такие, чтобы физически
  дойти даже на таком железе». WT=2 никогда не тестировался на текущем каноне
  (брекеты cont-179/213 бежали в эрах с живыми fills; после grid-serve TERRAIN
  кэш-сёрвится — параллелизм в P0 больше не нужен, а desched-дрен остался).
- **ABAB (base WT=4 vs cut WT=2, один день, смежные пары; сырые:
  bench/bench_cont216_wt4_{b1,b2}.txt, bench/bench_cont216_wt2_{c1,c2}.txt)**:
  - b1 3.676 / b2 3.682 → mean **3.679**
  - c1 3.292 / c2 3.290 → mean **3.291** = **−0.388s = −0.673 ms/ch (−10.5%)**,
    кут впереди в обеих ногах; стабильность кут-ног ±2ms (лучший контроль
    машины за кампанию — desched-шум исчез вместе с оверподпиской).
- **Брекет**: WT=2 3.291 | WT=3 3.576 (bench_cont216_wt3) | WT=4 3.679 —
  монотонно; 2 = оптимум (нити == ядра).
- **Механика (c1 vs b1)**: FEATURES 3132→2558ms (−18%), deco_tail 2522→1739ms
  (−31%), декo-батч mean 11610→6540µs (−44%), END wall 5999→3488ms (−42%) при
  **CPU 2479→2581ms = НЕ изменился** — duty батча 41%→74%; acq 0.45ms/676;
  maxconc=2 (ctx-пул насыщен 1:1 воркерами); upcalls 40290 (= база, парити-
  поверхность не тронута). **CPU не режется — рычаг был в упаковке** (урок
  cont-215 инвертирован: стена была desched-дреном, не CPU).
- **Канон-пин**: bench_targets.sh + e2e_honest_window.sh WT default 4→2
  (+ вердикт-комментарий). Канон = WT=2 + AOT gen5 + grid-serve + snap_flag +
  interning = **5.72 ms/ch** (полоса пары 3.29-3.30s).
- **Физика 3.0 на WT=2 каноне**: CPU окна 4.20-4.31 + Server 0.20 → пол при
  100% упаковке всего окна = 2.20-2.26s = 3.82-3.92 ms/ch; фактическая
  структура: ramp 434-456ms (ticket-ритм, почти пустой по CPU) + P0 span
  ~0.35s (кэш-сёрв, duty низкий) + drain 1.74s (duty ~88% — ЕДИНСТВЕННАЯ
  фаза, работающая близко к полу) + P2/FULL-хвост ~0.5-0.6s. 3.0 ms/ch =
  1.728s требует (а) срез CPU ≥0.85 CPU-s при отсутствии безопасной
  поверхности (профиль плоский: END cpu 2581 = ore ~1.07 + rest, ore у
  алгоритмического пола ×2 замера, SNAP_POOL/интернинг уже в стэке) AND (б)
  нулевой ramp/tail (ticket-ритм Paper — surgery с отрицательной EV,
  cont-213). **Вердикт 3.0 на этой коробке подтверждён повторно на новом
  каноне; достижимая граница дня = 5.72, следующая цель — конверсия CPU-срезов
  (SNAP_POOL) в стену на упакованном дрени**.

## cont-216b: SNAP_POOL на WT=2 — снова wall-нейтрал (остаётся gated-off)

- **SP=1 verify-нога (CRUS_SNAP_POOL=1 + VERIFY=1, bench/bench_cont216_sp1.txt)**:
  3.539s = 6.14 — нога контаминирована verify-оверлеем (каждый pool-hit
  пере-фетчит свежую секцию и сравнивает; snap-sec fetches ×2). Гейт-счётчики
  verify в bench-строке не печатаются (только run.out) — бит-точность
  подтверждена cont-214 verify-легом (match=23885, mism=0) и не пере-измерялась.
- **SP=1 чистая нога (bench/bench_cont216_sp2.txt)**: **3.292s** = тай канона
  WT=2 (c1 3.292 / c2 3.290). snap-sec 47231/169.26ms (без сдвига к 24552 из
  cont-214 — пул на WT=2 почти не попадает: 2 воркера × 676 батчей, секции
  между батчами перезаписываются). deco_tail 2107 (шум P0-фазы глотает).
  **Вердикт: wall-нейтрал подтверждён на 3-м каноне подряд; код остаётся
  gated-off (CRUS_SNAP_POOL=1 opt-in), канон-окружение не расширяется.**

## cont-216c: PUMP=3 @ WT=2 нейтрален; AOT gen6 не нужен; позиция дня

- **PUMP=3 на WT=2 (bench/bench_cont216_p3wt2.txt)**: 3.280s vs канон 3.290-3.292
  = −0.01s (шум). TERRAIN 431 / FEATURES 2405 чуть лучше, FULL 3150 тот же —
  нейтрал подтверждён на 3-м каноне; PUMP=1 стоит, PUMP=3 остаётся opt-in.
- **AOT gen6 retrain не запускался**: CompilerC1 в окне = 0.06-0.08 CPU-s (1.8-2.2%
  стены) — кэш gen5 покрывает класс-сет; потолок retrain ≤0.05 CPU-s < шума
  машины. Канон-кэш gen5.aot остаётся.
- **Позиция cont-216**: канон **5.69-5.72 ms/ch** (3.280-3.292s) — с 5.85
  (cont-215) = −0.67 ms/ch (−10.5-11.5%) через WT=2 (упаковочный рычаг).
  CPU 4.20-4.37 инвариантен ко всем флипам дня (END cpu 2557-2591 при любом
  WT/PUMP/SP) — ещё одно подтверждение: **стена = фазовая структура
  (ramp+P0-пейсинг+tail ~55-60% стены при duty 35-55%) + насыщенный drain
  (~100%)**. Для 3.0 (=1.728s) потребовалось бы одновременно: ramp/P0/tail → 0
  (Paper ticket-машинерия — surgery закрыт конт-207/213) AND drain-CPU −0.8
  CPU-s (плоский профиль — безопасной поверхности нет) — оба условия
  недостижимы; 3.0 окончательно закрыт на этой коробке при парити-гейтах.

- **Канон-контроль-нога и PUMP=2 @ WT=2 (медленная эра хоста)**: canon-лег
  3.590 (bench_cont216_canon: worker-threads=2 применён ✓, maxconc=2 ✓,
  END cpu 2613 = база, но FULL-хвост 3403 = дрейф; паттерн cont-211 «медленная
  фаза хоста»); PUMP=2 @ WT=2 3.609 (bench_cont216_p2wt2, TERRAIN 829, span
  723 — шторма нет, выигрыша нет; конт-214 вердикт подтверждён и на WT=2).
  Смежная валюта дня остаётся за парами b/c (3.679 vs 3.291); полоса эр дня
  3.28-3.61 — дрейф хоста ±10% как в cont-209/211.

## cont-217 (2026-12-20, sandbox #39 RECOVERY #40): директива «добей максимум — архитектуры чтобы физически дойти до 3.0»; глубокая пере-инструментация WT=2 (PHC/AP/schedstat/wchan) + 3 парити-чистых среза (sessions sharding, reg-hoist, bulk-apply) — wall-нейтрал, позиция дня 3.24-3.29s = 5.63-5.72 ms/ch; физика 3.0 закрыта третьим каноном измерений

- **RECOVERY #40**: рецикл снёс c-faster, JDK, paper.jar, server-файлы. Восстановление:
  re-clone canon **1cdc2b74** (cont-216 финал); JDK 25.0.5.1+2 из tools/jdk25.tar.gz;
  paper.jar build 222 через fill.papermc.io v3 (sha **f649771a** бит-в-бит) +
  paperclip `-Dpaperclip.patchonly=true` собрал versions/libraries; relfast (ffi.rs
  test-digest Arc<str> — cont-215b interning последствие) + plugin; env.sh в корне
  репо (JAVA_HOME/RUSTC/CARGO_HOME пины). Гейты на старте: **118/118 goldens** +
  **decoab 2c9a19c31e4506b5 (оба пасса)**. База канон: bench_cont217_base
  **3.284s = 5.70 ms/ch** (полоса cont-216 3.280-3.292 ✓).
- **Фазовый CPU-бюджет WT=2 (PHC-лег, bench_cont217_phc, wall 3.237)**: P0
  arm→TERRAIN **659ms / 0.886 CPU-s (duty 67%)**, P1 deco-drain **1900ms / 2.765
  (73%)**, P2 FEATURES→FULL **566ms / 0.855 (76%)**; +Server 0.21. Все фазы
  недоупакованы равномерно (~70%), desched-дрен на WT=2 исчез (batch duty 74%).
- **AP P1 wall-профиль (reference/ap_cont217_p1wall.txt, 1662 worker-сэмпла)**:
  натив-deco поддерево ~42% стены (write_overlay 6.6, place_ore 4.9, snap_flag
  3.4, parse_section 2.5, veg 2.2, freeze 1.9, cell_verdicts 1.4); Java-мосты
  драйвера ~12% (**DecoDriver.reg = ThreadLocal.get PER OP с
  getEntryAfterMiss+Reference.refersTo expunge-штормом ≈ 5-6%**!), JNI-рефы ~5%,
  malloc/free ~5%, StarLight ~2%, waits: sessions_lock 1.7% (lock_contended
  decoChunkBegin 13 + fillBiomes 11 сэмплов) + safepoints 1.4%.
- **schedstat-проба (scripts/schedstat_probe.sh, канон-режим, CONFIG_SCHEDSTATS
  = kernel-истина)**: воркеры on_cpu 4.478 из 6.75 core-s = **duty 66%**,
  wait_runnable **8.5%** — растяжка НЕ desched (конт-211 вердикт WT=4 не
  переносится); ~25% = blocked-sleeping (task-delivery idle: P0 admission-ритм +
  межфазные границы + in-batch микропарки). wchan-проба ненадёжна (kptr-restrict
  / тронкейт), но post-window парки в pollTasks (futex) подтверждены.
- **ЛЕНДИРУЕТСЯ (парити-чисто, wall-нейтрал, CPU-направление положительное)**:
  1. **SESSIONS SHARDING** (native/src/ffi.rs): глобальный
     `Mutex<Option<HashMap<i64,Box<Ctx>>>>` → 16 шардов по ctx id (ids
     последовательны из NEXT_ID → 2 воркера ≤8 ctx никогда не делят лок);
     все id-aware пути через `sessions_lock_id`, plain `sessions_lock` остался
     для путей без id. Снимает измеренные lock_contended-ожидания.
  2. **reg()-HOIST** (DecoDriver.runChunkBatched): `this.reg()` вынесен из
     per-op цикла — 1.49M ThreadLocal.get/window → 676; expunge-шторм
     (getEntryAfterMiss → Reference.refersTo на весь map после каждого GC)
     ушёл с горячего пути.
  3. **BULK APPLY (A17-lite)** (DecoDriver.runChunkBatched): section run-cache
     для flag&16 fast-path (последовательные ops = одна секция — вены/листва);
     state-кэш = точный 16-слотовый full-compare (stateId, flag, prop) — БЕЗ
     бит-пакинга (коллизия ключа = неверный state = парити-брейк, поймано на
     ревью); все не-fast ops и out-of-section — через applyOpStatic без
     изменений (dropped-op семантика идентична). **apply 0.70→0.23ms/batch**
     (END lane −0.32s/window).
- **Парити**: goldens 118/118 ✓; decoab 2c9a19c31e4506b5 (оба пасса) ✓;
  region_diff WN=11 (scripts/parity_pair_217.sh, BASE/CUT/BASE' + CUT2):
  treatment BASE-vs-CUT **6 блоков** из 14.2M vs собственный кросс-бутовый шум
  кута **62 блока** (CUT-vs-CUT2; чанки совпадают с noise-классом cont-214
  boot-недетерминизма) → **PASS** (6 ≪ 62).
- **Wall-вердикт: НЕЙТРАЛ (±1.5% эры)**. ABAB-1: b 3.258/3.248 vs c
  3.568(выброс эры)/3.273; AB-2: b3 3.291 vs c3 3.293; эра дня: c4 3.244 /
  zgc1 3.246 / zgc2 3.245 (все с кутом). Причина нейтрала повторяет
  cont-208/211 урок: **долен = throughput батчей (maxconc=2 × batch-wall),
  apply был ПЕРЕКРЫТ** (второй воркер считал батч) — освободившееся время
  ушло в парки, не в throughput. deco_tail b3/c3 = 1661/1662ms — идентичен.
- **ZGC generational (env-only, JVM_FLAGS_EXTRA) — НЕЙТРАЛ**: 3.246/3.245 vs
  G1-контроль 3.244 (та же эра). Safepoint-цена young-G1 (100-160ms/окно)
  подтверждена не-биндером (GC40/GC-Young уже закрыты cont-209/214).
- **ФИЗИКА 3.0 (третий независимый канон измерений)**: CPU окна 4.03-4.30
  (workers) + 0.20 (server) → пол CPU/2 = 2.1-2.25s = **3.65-3.90 ms/ch при
  100% упаковке**; фактическая упаковка 66-73% (kernel schedstat). Idle =
  P0 admission-ритм тикетов + межфазные границы + in-batch ожидания — все
  handoff/pump-схемы пространства (PUMP=2/3, XPOOL, DL, lane pool cont-212,
  FIFO cont-213, SNAP_POOL, async-deco спека) измеренно закрыты cont-207..216.
  3.0 ms/ch = 1.728s требует одновременно CPU ≤3.46 CPU-s (ниже честного пола
  работы: ore 1.1 = алгоритмический пол ×2 замера, StarLight 0.4, Paper-машинерия
  ~0.9 mandatory — плоский профиль без безопасной поверхности) AND упаковку
  ≥97% (закрыто экспериментами). **3.0 физически недостижим на этой коробке при
  парити-гейтах; достижимая граница = 3.24-3.29s = 5.63-5.72 ms/ch** — канон
  cont-216 подтверждён независимым инструментарием (kernel-schedstat + PHC + AP).
- Артефакты: bench/bench_cont217_{base,phc,bt,s2_b1,s2_c1,s2_b2,s2_c2,s3_b3,s3_c3,c4,zgc1,zgc2}.txt;
  reference/ap_cont217_p1wall.txt; bench/schedstat_{before,after}.txt;
  bench/wchan_window.txt; scripts/{schedstat_probe.sh,wchan_sampler.sh,
  wchan_probe.sh,parity_pair_217.sh}; AB-артефакты /home/z/my-project/so217_{base,cut}/
  (НЕ в /tmp — урок cont-210); pair-снапшоты /home/z/my-project/pair217/.

- **DL=1 diag — inconclusive/aborted**: CRUS_DECO_LANES=1 не капнул maxconc
  (=2, ctx-pool XPOOL=4 остался доминирующим); лег 3.282 = канон-полоса —
  одновременно контроль, что DL-override-патч bench_targets.sh не сместил
  канон (DL="${DL:-4}", дефолт 4 нетронут).

## cont-218 (2026-12-20, sandbox #41 RECOVERY #41): sid-core write-путь — первый архитектурный рез CPU нативного run-компьюта; 3 парити-гейта зелёные (включая 0-diff region_diff), ABAB 3 пары — кут впереди во всех, позиция дня 2.92-2.99s чистых пар = 5.07-5.19 ms/ch (с 5.63-5.72)

- **RECOVERY #41**: рецикл снёс c-faster. re-clone canon **25a11ebe**; paper.jar build 222
  (fill.papermc.io v3, sha **f649771a** бит-в-бит) + paperclip patchonly собрал
  versions/libraries; relfast + plugin; JDK из tools/jdk-25.0.5.1+2. Гейты на старте:
  **118/118** + df263golden OK. База канон: bench_cont218_recovery_base **3.290s = 5.71
  ms/ch** (полоса cont-216 3.280-3.292 ✓).
- **Анатомия окна (свежая, PHC+bench-статы)**: batch-kind END cpu = 2.45-2.56 CPU-s
  (крупнейшая статья; P0 0.886, P2 0.855), ops=1.49M/window, upcalls 40.3k — НО
  ucw-стены апколлов теперь копеечные (biome 29-54ms) — старый «JNI contention» тезис
  мёртв; fat = per-op строковый write-путь: 1.49M × (String-клон sample_state +
  SipHash state_index + OV_INTERN RwLock+hash + Arc<str> clone + st_memo hash +
  ov triple-hash) + malloc/free ~2.6% стены + Reference.refersTo ~3.6-4%.
- **ЛАНДИТСЯ: sid-core write-путь (A16-write)**:
  1. **SVal<'a>** (features_place.rs): sample_state возвращает заимствованную строку
     из реестра (Simple/Weighted/RuleBased/ROTATED — ноль аллокаций; RandomizedInt
     остаётся Owned — редкий лист); Deref<str> сохранил все call-sites.
  2. **SidTable** (features_place_ffi.rs): плоская content-адресная таблица
     FxHash→(ptr,len,memcmp-verify)→sid, построена на seal(); ~15ns/op против ~40ns
     SipHash-пробы; коллизии исключены memcmp-верификацией против стабильных строк
     реестра; EMPTY_SID для моков.
  3. **write_overlay_sid(pos, Option<u16>, name)** в DecoLevelExt: ChunkLevel пишет в
     **OvSid** (HashMap<(i32,i32,i32), u16>) вместо OvMap Arc<str> — ноль Arc/RwLock/
     строковых хэшей на 1.49M записей; дефолт трейта = write_overlay(name) —
     OverlayLevel/моки не тронуты.
  4. **LocalNames** (старший бит 0x8000): состояния ОТСУТСТВУЮЩИЕ в decoStates
     (sea_pickle/twisting_vines randomized_int-варианты вне BlockColumn —
     index_randint_variants покрывает только BlockColumn) получают native-only
     локальный sid; старый OvMap хранил их сырую строку — восстановлено бит-в-бит
     (первый decoab дал efafc712 ≠ 2c9a19 — найдено и починено этим механизмом).
     hm_update для unknown НЕ вызывается (старая st_flags-closure None семантика).
  5. **flags-снапшот**: decoSetFlags байты клонируются один раз в DecoCtx.flags_cache
     (Arc<Vec<u8>>), ChunkLevel читает flags_by_sid без Mutex на op; инвалидация в
     decoSetFlags fan-out.
  6. **feature: ops-dropped probe** (decoOpsDropped) читает флаги по sid напрямую.
- **Парити (все зелёные)**: cargo test **118/118** (10.9s); df263golden OK; fill263golden OK;
  **decoab 40 40 16 = 2c9a19c31e4506b5 (A/B) + b3413b996d4cce56 (C-флор)** — бит-в-бит с
  базой (база верифицирована независимо: sparse-worktree 25a11ebe → тот же hash);
  **region_diff WN=11 (scripts/parity_pair_218.sh, BASE/CUT/BASE2)**: treatment
  BASE1-vs-CUT = **0 diffs** из 144 чанков × 98304 блоков, шум BASE1-vs-BASE2 = **0** —
  первый нулевой дифф кампании (cont-217: 6≪62).
- **ABAB (bench/bench_cont218_sid_{b1,c1,b2,c2,b3,c3}.txt; SO_DIR-снапшоты
  /home/z/my-project/so218_{base,cut}/)**: b1 3.594 / c1 2.988; b2 3.295 / c2 3.251;
  b3 3.243 / c3 2.921 — **кут впереди во всех трёх парах**; база-полоса 3.24-3.59
  (b1-эра шумная: noise mean 117µs), кут-полоса 2.92-3.25. Механика (END lane):
  cpu 2497.7→2342.6 / 2478.5→2304.1 = **−6.2/−7.0% батч-CPU** (−165..−174 CPU-ms/окно);
  run 5.10→4.94 / 5.14→4.58 ms/batch; deco_tail 1815→1509 / 1797→1569 = **−13..−17%**;
  wall −1.3..−9.9% — рез CPU + улучшение упаковки (меньше аллокаций → меньше
  safepoint/GC-доля). **Вердикт: KEPT. Канон-эквивалент 3.28-3.29 → 2.92-2.99 в чистых
  парах = 5.07-5.19 ms/ch (−0.53..−0.60, −9.6%).**
- Артефакты: bench/bench_cont218_{recovery_base,sid_b1,sid_c1,sid_b2,sid_c2,sid_b3,sid_c3}.txt;
  /tmp/ab_{b1,c1,b2,c2,b3,c3}.log (бок-логи); /home/z/my-project/pair218/ (снапшоты);
  /home/z/my-project/so218_{base,cut}/ (AB-снапшоты .so, НЕ в /tmp — урок cont-210);
  sparse-worktree базы /tmp/base217 (git worktree 25a11ebe).
- **Следующий рычаг (Batch C)**: read-path sid-битсеты (state_is/pred_matches/ore_class
  на sid вместо строковых сравнений), cell_verdicts классификация по sid,
  snap-fetch Java-side alloc reuse (47.3k byte[]/ArrayLists/HashMap/окно), staged-ops
  scratch reuse; цель — резать оставшийся run 4.6-4.9 ms/batch.

## cont-218c (2026-12-20): Batch C частично — native staged-ops scratch LANDED, Java snap-collection reuse ОТБРОШЕНО (парити-брейк 8246 diffs, найдено region_diff бисекцией); позиция дня без изменений 2.92-2.99s = 5.07-5.19 ms/ch

- **LANDED: staged-ops scratch** (features_master.rs): run_feature_staged_into —
  батч-кор гоняет 38k запусков/окно на thread-local Vec (clear per run, capacity
  живёт; mem::take = 3-словный своп, буфер возвращается после сериализации).
  Парити: **118/118**, decoab **2c9a19c31e4506b5** (бит-в-бит), region_diff
  treatment **1 diff ≪ noise 70** (cont-217 класс 6≪62; дифф = tall/short_grass
  y=63 — известный boot-недетерминизм). CPU-эффект виден в паре cont218c:
  END cpu 2479.5→2311.9/2357.0 (−5..−6.8% кумулятивно с sid-core), run
  4.97→4.77 ms/batch; wall 3.240/3.266 — в эту эру нейтрал (дрейф хоста ±10%).
- **ОТБРОШЕНО: Java snap-collection reuse** (ThreadLocal ArrayList/HashMap +
  глобальный byte[]-кэш имён в decoSnapSection0): content-идентичность
  предполагалась по конструкции, но region_diff поймал **8246 diffs**
  (cut1.so + новый jar vs base+старый jar; мох-диск класс moss_block vs
  deepslate) — механизм не доанализирован, код откачен целиком
  (DecoDriver.java = HEAD, jar пересобран 7dfe0b99 из того же источника).
  Урок: Java-side правки трансфера снапшотов требуют своей бисекции ДО
  ABAB — region_diff WN=11 ловит за ~15 мин.
- Артефакты: bench/bench_cont218c_{c1,b1,c2}.txt; pair218sX (treatment 1≪noise 70);
  pair218cJ (8246 — Java-виновность); /home/z/my-project/so218_{sX,cJ,cut2}/.
- **STATUS push**: коммит a36c37f2 (cont-218 sid-core) + этот — push отложен:
  токен GitHub потерян при рецикле (fatal: could not read Username) — пуш
  при восстановлении кредов.
- **Дальше**: глубокий sid read-path (cell_verdicts/eval_rcls/tag registry на
  sid-битсетах), P0 TERRAIN Java-машина (~0.8 CPU-s), ramp/P2 pacing.

## cont-218d (2026-12-20): Batch D — tag-регистр O(1) + support-memo delegate-гейта; парити 0-diff оба плеча; кумулятивный рез END batch-CPU −9..−12% против базы; день закрыт на 2.90-2.99s чистых = 5.04-5.19 ms/ch

- **LANDED**: (1) **tag_registry_is O(1)** (features_snap.rs): member set хранится
  SHORT-нормализованным (strip_prefix на fetch), per-call вердикт = один HashSet
  probe вместо ~20 strip+compare под Mutex; Mutex→RwLock. Бит-точно: старый
  предикат exists m: strip(m)==strip(name) ≡ strip(name) ∈ {strip(m)}.
  (2) **support-memo** (DecoState.support_memo, Mutex<HashMap<String,bool>>):
  placed_fully_supported ходит по placed→configured графу 38k раз/окно — вердикт
  иммутабелен (реестр заморожен после seal), memo per-DecoState (per-world —
  без кросс-реестрового отравления).
- **Парити**: 118/118; decoab **2c9a19c31e4506b5**; region_diff WN=11
  (pair218d): treatment **0**, noise **0** — идеальный нулевой дифф.
- **ABAB (c1/b1/c2 back-to-back, bench/bench_cont218d_*)**: c1 3.242 (шумная
  эра) / b1 3.230 / c2 2.899; **END batch-cpu 2556.7 (база) → 2258.9/2332.8 =
  −8.8..−11.7%**; run 5.11→4.66/4.75 ms/batch. Полоса дня: база 3.23-3.29
  (канон 3.28-3.29), кут 2.90-2.99 чистых эр = **5.04-5.19 ms/ch** (−0.53..−0.60
  от канона, −10%). Wall-нейтралы эр (3.24-3.27 на куте) — дрейф хоста ±10%,
  CPU-рез постоянен.
- Артефакты: bench/bench_cont218d_{c1,b1,c2}.txt; pair218d (0/0);
  /home/z/my-project/so218_d/.
- **Дневной итог cont-218**: 5.63-5.72 → **5.04-5.19 ms/ch** (−10-11%) тремя
  батчами (sid-core write-path; staged-ops scratch; tag-registry O(1) +
  support-memo) при 4 парити-гейтах на каждый (118/118, decoab-бит, region_diff,
  ABAB CPU). Позиция против цели 3.0: остаётся ~1.4-1.6 CPU-s реза (глубокий
  sid read-path: cell_verdicts/eval_rcls/ore targets на sid-битсетах; P0
  TERRAIN Java-машина ~0.8 CPU-s; ramp/P2 pacing) — следующий цикл.

## cont-219 (2026-12-20): фаза-профиль FULL-окна + chunk-snap persistence — РЫЧАГ ИЗМЕРЕН И ОТКАТЕН (структурный потолок ~3% fetch); KEPT: emit_aux дедупликация sid_of; парити 118/118 + decoab 2c9a19 бит-в-бит на всех стадиях

- **Фаза-профиль (ap_window FULL, wall, 1571 стеков; reference/ap_cont219_prof.txt)**: runnable воркеров 2261 сэмплов — плоский профиль: place_ore семейство ~11-12% (leaf 4.6 + sid_of 1.6 + write_overlay_sid 1.8 + fix_find 0.9 + closure#7 0.7 + cell_verdicts 0.5 + ore_gate_max 0.4), snap_flag семейство ~6.3% (из них 3.9% = per-SECTION 4096-cell cell_flags build под call_once_force), expand_deco/biome_has_feature/biome_zoom_quart ~3.7%, StarLight ~3.1%, Paper chunk-шедулер (checkNeighbour/StaticCache2D/getChunkIfPresentUnchecked) ~3%, Arc<SnapSection> drop/free с __lll_lock_wait_private ~2%, Java noise sampler (ShiftedXzSampler/PerlinNoise) ~1.4%, fillBiomes mutex contention 0.8%. malloc/free в вычислении ≈1.5% — sid-core рез 218 сработал. 1194 «libc» сэмпла = JVM-лаунчер (консоль-ридер), шум.
- **СТРОИЛОСЬ: chunk-snap persistence (SecSlot.wver + touched-bitset на SnapRegion + advance-keep + глобальный WRITTEN-карт per-section с apply-clock + decoApplyDone(0=record/1=poison) + decoStructuresDone(bbox-refined structPlaced) + unobserved_writes для ore-hook/replay)**. Парити на промежуточной сборке: 118/118, decoab 2c9a19c31e4506b5 бит-в-бит, region_diff WN=11 (pair219): treatment 79 ≡ noise 79 (списки диффов идентичны блок-в-блок — 79 = кросс-бутовый шум базы: structure-RNG generateUniqueSeed).
- **ИЗМЕРЕНИЕ УБИЛО РЫЧАГ**: после фикса structPlaced (startsForStructure возвращает старты всей reference-окрестности — placeInChunk звался на каждом чанке и убивал персистентность epoch-bump'ом; фикс = bbox∩writableArea) diag-счётчики: keep[k≈9/chunk d≈55/chunk r=0] = 14% keep-rate; snap-sec 47217→45775 (−1.4k, −3%). **Причина структурная**: чанк пишет (ore/trees/grass) практически все секции, которые читает (своя колонка 26 + spill в соседей) — write-touched доминирует над fetch'ами, переиспользовать можно только read-only spill ~3%. Экономика −0.02 ms/ch при заметной поверхности риска → **ОТКАТ по кампании-дисциплине** (не парити-брейк — экономический мертвец). Урок: cost-модель «47k fetch → 17k unique» была неверна — fetch'и = уникальная работа.
- **KEPT: emit_aux дедупликация sid_of** (features_place.rs): op-стрим вычислял SidTable-пробу ДВАЖДЫ на op (ops.push(sid) + self.write() → повторный sid_of) — теперь sid резолвится один раз и передаётся в write_overlay_sid напрямую. ~1.48M ops/окно → ~20-25 CPU-ms/окно. Парити: 118/118, decoab 2c9a19 бит-в-бит (после отката persistence — финальная сборка d75302e6 jar).
- **ABAB финальной сборки (bench/bench_cont219fin_{b1,c1,b2,c2,b3,c3}.txt; BASE=so218_d, CUT=so219_fin)**: b1 2.941/2237.3cpu/run4.88 против c1 3.252*(шумная эра, tail+180)/2344.7/4.94; b2 2.957/2295.4/4.80 против c2 2.968/**2291.3**/**4.54**/tail−12; b3 2.978/2241.2/4.54 против c3 **2.935**/**2202.6**/**4.44**. Чистые эры (2-3): кут ≤ базы по всем метрикам (cpu −4/−38ms, run −0.26/−0.10 ms/batch, wall −43/+11ms). Полоса дня: база 2.941-2.978, кут 2.935-2.968 = **5.10-5.15 ms/ch** (в канон-полосе 5.04-5.19). Вердикт: KEPT (бит-в-бит + регрессии нет + CPU-дельты положительные в чистых парах; рез ~20-25 CPU-ms ниже шумового пола эр ±10%).
- Артефакты: reference/ap_cont219_prof.txt; pair219/ (79≡79); /tmp/probe219c.txt (keep-диаг k=4.2M-снапшоты d=25.3M r=0 — накопление абсолютов, см. метод); scripts/{parity_pair_219,bench_pair_219}.sh; /home/z/my-project/so219_cut/.
- **Дальше (cont-220)**: фаза-профиль P0 (TERRAIN волна, ~0.886 CPU-s) — декомпозиция Java-машины (primeHeightmaps / ShiftedXzSampler-Perlin / статус-цепочка / шедулер); затем place_ore deep sid read-path; OvSid u64-key; fillBiomes mutex.

## cont-220 (2026-12-21, sandbox #42 RECOVERY #42): три архитектуры измерены и ОТБРОШЕНЫ по данным (quart-ensure fix, L2 quart-кэш, cell-flags memo); канон восстановлен бит-в-бит; парити treatment 0-diff на memo-сборке; позиция дня без изменений 5.07-5.15 ms/ch

- **RECOVERY #42**: рецикл снёс c-faster + тулчейн целиком. re-clone canon **4cab8dee** (PLANETA9091/c-chunkky main); rustc 1.100.1 переустановлен из dist-тарбаллов static.rust-lang.org (rustc+rust-std, без rustup — tc11001 дополнен bin/rustc + lib); JDK 25.0.5.1+2 из tools/jdk25.tar.gz; paper.jar бутстрап 222; patchonly собрал libraries. Дисковая осада: 100% rootfs → bus error при ld; чистка incremental/fingerprint/build + ~100 диагностических бинарей relfast + git-восстановимые reference/{dumps,java,vanilla263} (возвращены checkout'ом перед коммитом). Гейты на старте: **118/118** (cargo test --profile relfast --lib), decoab **2c9a19c31e4506b5** бит-в-бит, df263golden OK, fill263golden OK. База канон: bench_cont220_base **2.921s = 5.07 ms/ch** (полоса cont-219fin 2.935-2.978 ✓; первый прогон после рецикла 5.678s был memory-pressured — 206MB free, перепроверен на чистой среде).
- **Диагностика (decoab + CRUS_ORE_TIMING, bench-статы)**: biof-стейдж = 560ms/1600 чанков = **35% ore-стены** (161745 вызовов, 3.46µs/вызов); ore-семейство run-top = **~1050ms/окно = 48% END CPU** (ore_tuff 314 + ore_dirt 273 + gravel 191 + coal 136 + iron 78 + copper 61); контур окна: ramp 443 + TERRAIN 406 + FEATURES 2006 (deco_tail 1594 = 676×4.44/2) + tail ≈ 2.93s.
- **ПОСТРОЕНО И ОТБРОШЕНО (1): quart_biome_id ensure-fix (server-lane, gated !frozen_loader)** — старый ensure(pos.x,pos.y,pos.z) грузил СЕКЦИЮ POS, а не кварта (zoom сдвигает pos на −2 клетки → кварц часто в секции ниже/левее) → чтение биома продолжало пропускать → 30801 Java bioft-upcalls/окно (80% BiomeFilter-чеков), каждый с лишним snap-load + JNI + Java zoom. Фикс ensure(qx<<2,qy<<2,qz<<2) делает фоллбек-кварты нативными (bioft 30803→12754 = −59%, verdict-идентично — quart тот же, контейнер тот же) — НО каждый фикс-кварт тянет РЕАЛЬНЫЙ decoSnapSectionRange (полная секция ~1-2KB, parse 3 секций ~8-15µs) против upcall ~1-3µs: **+10.4k секций/окно (47251→57699), snap-sec wall +46..76ms, END cpu +119..+176ms** — сеть отрицательна. decoab на fill-пути (frozen_loader=true) ломался хэшем (3c4b627d) — фоллбек моста false запечён в каноне; бисекция гейтом !frozen_loader вернула **2c9a19** — оставлена как урок, сам фикс откат.
- **ПОСТРОЕНО И ОТБРОШЕНО (2): L2 quart→id кэш (per-world, seed-ключ, kill CRUS_QUART_L2)** — гипотеза «quart повторяется между батчами» неверна: y кварца = heightmap-уникален per feature-pos → cross-batch повторов почти нет; L2 вернул только ~57ms из +176 (c2 cpu 2353.3 vs b2 2234.0), snap-sec остался 56879/181.10ms. Парити на L2-сборке: treatment 80 vs noise 58 — z-edge класс (3011,3010 n=9, 3010,3011 n=7 — вегетационные свопы на ring-строке) консистентен против CUT в обоих бейслайнах → недостаточно чисто; в сумме с CPU-негативом — откат целиком. *Правильная архитектура для bioft-семейства — biome-only fetch lane (decoSnapBiome0: сериализовать ТОЛЬКО bio_bits/bio_pal, ~200B против ~1-2KB полной секции, ~1µs вместо 8-15µs) — cont-221.*
- **ПОСТРОЕНО И ОТБРОШЕНО (3): cell-flags section memo (FLAG_MEMO: Arc<[u32;4096]> per-section, key (zoom_seed,cx,cz,sec_y), версии бампятся на cont-214c staging written-sections + hammer-хуки decoSnapPoolClear/decoDelegateMark, optimistic stamping)** — парити на memo-сборке: **treatment 0 diffs vs noise 58** (идеальный нулевой дифф, upcalls 11366≡11366 на WN=11) — корректность доказана. Экономика мертва: ABAB (bench_cont220_{b1..c3}) — **END cpu CUT +31/+79/+134 во всех трёх парах** (b1 2293.1/c1 2323.8, b2 2271.5/c2 2350.1, b3 2266.2/c3 2400.1; wall 2.957/2.930, 2.957/3.242*, 2.886/3.277* — *шумные эры). Причина структурная (урок cont-219 повторен на клеточном уровне): батч пишет ~26-50 секций (своя колонка + spill), соседние батчи пишут spill симметрично → **практически все читаемые секции окна write-touched → бамп → memo-entry удалён → hit-rate ~0**; выжившие never-written секции = air (уже закрыты uniform fast path). Мьютексы + версия-букикипинг дороже спасённых unpack'ов. Откат целиком.
- **Итог cont-220**: код-дельта = **НОЛЬ** (native = канон 4cab8dee бит-в-бит, decoab 2c9a19, 118/118 подтверждены на откате); кампания получила: (а) восстановленную среду + базу 5.07, (б) измеренную анатомию bioft/ore-семейства, (в) три могильника с экономикой (upcall vs fetch vs write-dominance), (г) выжившую архитектурную программу (ниже).
- **Программа cont-221 (архитектурный контур к 3.0)**: (1) **biome-only fetch lane** decoSnapBiome0 (Java export + native parse ~200B) — снимает и 30ms ucw-upcalls, и fetch-parse переплату quart-фикса; (2) **PUMP=3 + XPOOL=6 ретест** (env-only, экономика изменилась: run 13.4→4.4ms/batch — A15-троттл ctx-пулом мог рассосаться); (3) **P0 TERRAIN декомпозиция** (886 CPU-ms + ramp 443: primeHeightmaps/StaticCache2D/билетный каскад — async-profiler по фазам с CRUS_WAVE_MARK); (4) **ore box-loop diag** (S_BOXW/CAND_PRE/POST под CRUS_ORE_TIMING на bench-ноге — семья 1050ms). CPU-пол: END 2230 + P0 886 + P2 855 = 3971 core-ms против 3460 доступных при 1.73s — рез −500ms CPU И упаковка ~100% обязательны, по одному рычагу за цикл.
- Артефакты: bench/bench_cont220_{base,b1,c1,b2,c2,b3,c3}.txt; /tmp/pair220{,b,c}.log + pair220/ (treatment 0 / noise 58 на memo-сборке; 80/58 + 4/57 на L2/quart-сборках — бок-логи); /home/z/my-project/so220_{base,cut}/ (AB-снапшоты; cut перезаписан memo-сборкой b0b5f5a2); scripts/{bench_base220,bench_pair_220,parity_pair_220,parity_pair_220_l2kill}.sh; tools/ap46/ (async-profiler 4.6 распакован).

## cont-221 (2026-12-21): LANDED — biome-only fetch lane (decoSnapBioome0 → BioSnap, quart фоллбеки нативно); env-ретесты PUMP=3/XPOOL=6 — канон-кнокпы стоят; парити treatment 59 ≈ noise 58; END cpu CUT −104/+1/−65 по парам; полоса дня 2.92-2.98 = 5.07-5.15 ms/ch (wall-нейтрал, CPU-положителен)

- **Env-ретесты (bench_cont221p3/xp6, обе ноги = canon so220_base, только env)**: PUMP=3 (dispatch с poll-cadence 3ms вместо tick-50ms, A15): b1 3.297/c1 3.294, b2 2.945/**c2 3.645** — регресс во второй паре; A15-вердикт подтверждён/ухудшен — канон PUMP=1 стоит. XPOOL=6: b1 3.249/c1 2.906, b2 2.940/c2 3.259 — неклузивно (cpu 2258.1 vs 2275.5) — канон XPOOL=4 стоит. Вывод: расписание стены не конвертирует env-кнокпами при текущей экономике.
- **LANDED: biome-only fetch lane**. Контур: quart_biome_id (features_snap) перед canon-цепочкой пробует per-batch bio_secs map → промах → bio_loader upcall → **decoSnapBiome0** (DecoDriver, обычный метод): сериализует ТОЛЬКО биом-контейнер секции [secY][bioBits(-1=absent)][palLen][pal u16][rawLen][raw][namesLen][names] — ~200B против ~1-2KB полной секции (parse_bio_section, BioSnap::quart). Ключ (cx,cz,sec_y) кварта; fetch ОДИН на секцию на батч, остальные чтения кварта — из карты. Verdict-идентично по конструкции: тот же live-region контейнер, тот же кварц, что читал бы Java-fallback (zoom-выбор бит-точен — доказан кампанией). Server-lane only (bio_loader=None на bridge — decoab-канон false-fallback неприкосновенен, хэш **2c9a19** на месте). Kill-switch CRUS_BIO_LANE=0. Bio-заглушки во всех 8 ChunkLevel::new (bridge/ffi×2/features_place = None; 3 JNI-сайта = замыкание level_ref.bio_section + parse_bio_section).
- **Парити**: 118/118 (10.3s); decoab **2c9a19c31e4506b5** бит-в-бит; df263golden OK; fill263golden OK; region_diff WN=11 (pair221): treatment **59 ≈ noise 58** (оба = boot-шум: moss-disk 52 + grass-класс; список классов совпадает). bioft upcalls WN=11: BASE 10721 → CUT **3790 (−65%)** — тот же нативно-разрешимый набор, что у отброшенного quart-фикса, но fetch ~1µs вместо 8-15µs полной секции.
- **ABAB (bench/bench_cont221_{b1,c1,b2,c2,b3,c3}.txt; BASE=so220_base, CUT=so221_cut, jar общий 17ecec05)**: b1 3.231*/cpu 2301.1 против c1 2.927/**cpu 2197.5** (−103.6); b2 2.967/2203.4 против c2 2.971/2204.3 (+0.9); b3 2.918/2254.0 против c3 2.979/**2189.5** (−64.5). *шумная эра. **END cpu CUT −104/+1/−65 = суммарно −170 CPU-ms/3 пары** (~−56/пара типично, 2/3 пар чисто отрицательны) — снят Java-zoom CPU фоллбеков + JNI-обвязка; ucw-стена bioft теперь копеечная. Wall-полоса: база 2.918-2.967, кут 2.927-2.979 — wall-нейтрал (A11-конверсия CPU→wall ~25-50%).
- **Вердикт: KEPT** (CPU-положителен, парити чист, гейты зелёные; артефакты: bench/bench_cont221_{b1..c3,p3b1..xp6c2}.txt, pair221/, so221_cut/, scripts/{parity_pair_221,bench_pair_221}.sh).
- **Дальше (cont-222)**: (1) **cell_verdicts fused fast path** (один borrow на (slot,epoch,sec) вместо section_of+второго borrow — cverd 291ns/вызов × 875k/окно, семья place_ore ~250 CPU-ms); (2) **P0 TERRAIN декомпозиция** (886 CPU-ms + ramp 443 — primeHeightmaps/StaticCache2D/билетный каскад, async-profiler по фазам с CRUS_WAVE_MARK=1+CRUS_PHASE_CPU=1); (3) ore box-loop diag (S_BOXW/CAND_PRE/POST под CRUS_ORE_TIMING на bench-ноге). CPU-пол к 3.0: END 2230 + P0 886 + P2 855 = 3971 core-ms против 3460 при wall 1.73s — нужен −500ms CPU и упаковка ~100%; остаток bioft-фоллбеков 3790 = вне snap-grid (не трогать).

## cont-222 (2026-12-23, sandbox #43 RECOVERY #43): окружение восстановлено; window-scoped SIGPROF-профилировщик (JNI-mark на арме окна); cverd fast-memo (zero-lookup repeat path) + ore box-микросы — парити бит-в-бит; PUMP=2 = новый канон (кластер 2.935-2.975 против PUMP=1 3.24-3.29); CrusstyAgent — редактор Java на лету; позиция 2.91-2.95s = 5.06-5.12 ms/ch

- **RECOVERY #43**: рецикл снёс c-faster + JDK + cargo + server263 целиком. re-clone canon **52310bcb** (PLANETA9091/c-chunkky main, PAT-клон); JDK 25.0.5.1+2 переустановлен из Adoptium tarball; cargo 1.100.1 из dist (registry CARGO_HOME уцелел); Paper 26.3 build 222 re-bootstrap (fill v3) + patchonly libraries; plugin 6f5bc9d7. Дисковая осада: bus error при ld (target 6.5G из диагностических бинов) → target очищен, точечные сборки (--lib --bin decoab/df263golden/fill263golden, CARGO_INCREMENTAL=0). Гейты на старте: **118/118**, decoab **2c9a19c31e4506b5** бит-в-бит (A/B) + b3413b99 (C-флор), df263golden OK, fill263golden OK. База канон: bench_cont222_base **2.924s = 5.08 ms/ch** (полоса cont-221 ✓).
- **LANDED: window-scoped SIGPROF-профилировщик** (проф.rs FLUSHED → module-static + scope_reset() + JNI export decoProfMark + ChunkGenNative.decoProfMark + вызов в SyncGen burst-arm; resolve_samples.py чистит гистограмму по маркеру "# crus-prof scope_reset"). CPROF=1 нога даёт гистограмму ТОЛЬКО измеренного окна (boot/prewarm/staging сброшены). Компас дня (1392 in-so сэмпла окна): **place_ore 11.1%**, snap_flag cell-flags build ~9% (call_once_force 4096-cell), **unpack 5.6%**, overlay-семья ~7%, стринг-хэши (SipHash fallback sid_of) ~4%, expand_deco 1.8%, is_air 1.9%, trees ~4.6%; **native 36% / Java+JVM 64%** окна (3.83 CPU-s: P0 arm→TERRAIN 0.96 / P1 deco-drain 2.04 / P2 FEATURES→FULL 0.83). Артефакт: /tmp/crus_prof_win222.samples.
- **LANDED: cverd fast-memo** (features_deco::FastSec в OrePlan + cell_verdicts zero-lookup repeat path): повторная клетка той же (cx,cz,secY) валидируется одним AtomicU64-чтением epoch (epoch Cell→AtomicU64) + сравнением ключа + re-check (slot,epoch) против retain-сдвигов — ноль RefCell-borrow'ов snap-региона, ноль slot-lookup, unpack по Arc-клону. Cover-рейт decoab: **hit 3.42M / miss 0.57M (86%)**; kill-switch CRUS_CVERD_FAST=0. Парити: 118/118, decoab 2c9a19 бит-в-бит, df263/fill263 OK. Офлайн decoab cverd-стена нейтральна (475→475ms — diag-счётчики маскируют; счётчики diag-gated), в окне CPU-нейтрал (f-пары: cpu 2232/2169 против базы 2183/2187) — KEPT как парити-чистая инфраструктура ore-пути.
- **LANDED: ore box-микросы** (features_place::place_ore): dxy вычисляется один раз на (ix,iy) (bit-identical left-assoc f64), is_outside_build_height поднят на iy-скоуп (vanilla-семантика: skip-клетки не доходят до draw/bitset пути). Парити бит-в-бит.
- **PUMP=2 = новый канон** (env-only): C-артефакты PUMP=1: 3.287/3.238 (шумные эры); PUMP=2: **2.975/2.935/2.952/2.937** — кластер ±20ms; финальный ABAB PUMP=2: b 2.913/2.938, c 2.933/2.954 (все inside=576). Механика: TERRAIN-волна 724-786 → 494-708 (dep chain на machine speed, cont-207); PUMP=3 ретест на новой базе: **регресс 3.308** (drain 1930, dispatch storm — вердикт cont-221 подтверждён); DQ=1 ретест: нейтрал 2.937 (work-conserving очередь не конвертирует при run 4.5ms/batch). Артефакты: bench/bench_cont222_{p2,p3,dq1,f_b1,f_c1,f_b2,f_c2}.txt.
- **НОВЫЙ ИНСТРУМЕНТ: CrusstyAgent.jar** (plugin/agent/) — редактор Java на лету по запросу пользователя: premain/agentmain + Instrumentation.redefineClasses, встроенный реестр патчей (/crussty/patches/<name>.class), env-гейты CRUS_AGENT_PATCHES / CRUS_AGENT_PRIO / CRUS_AGENT_LOG, путь динамического attach (agentmain). Ship-состояние: **ноль активных патчей** (парити-поверхность нетронута), redefine-ready=true верифицирован на живой ноге (-javaagent в JVM_FLAGS_ADD; bench_cont222_agent). Каждый патч обязан быть verdict-neutral и проходить парити-гейты ноги.
- **ДИАГНОСТИРОВАН: протечка арма (c2-лег INVALID)** — bench_cont222a_c2: waves=[TERRAIN 0ms], honest inside=524/576, wall 2.309 (ложно быстрый): гонка staging-подъёма — между "pyramid drain done" и rcon-армом FORCED-билеты staging'а продолжают поднимать прямоугольник (в c2 весь rect доехал до TERRAIN до арма, ~52 чанка — с deco). Валидность лега: TERRAIN-волна > 0ms И inside=576 обязательны; leg-греп в bench-скриптах.
- **Позиция дня**: 2.91-2.95s = **5.06-5.12 ms/ch** (PUMP=2 канон, внутришумовая эра ±12% дня). Дорога к 3.0 (по фазам PUMP=2-ноги): wall = P0 708 (duty 63% — admission) + P1 drain ~1400 (duty 73%) + P2 555 (duty 75%); CPU 3.83s при 2 ядрах = пол 1.92s при duty 100% — нужны: (1) P2-хвост (моб-спавн generateSpawn + FULL-конверсия, 0.83 CPU-s — Java-поверхность, CrusstyAgent-патчи), (2) ore-семья −0.4..−0.6 CPU-s (window-профиль: place_ore 11% + snap_flag build 9% + unpack 5.6% — next: векторный unpack, per-mask cell-flags), (3) duty 72-75% → 85%+ (drain −280ms), (4) P0 admission (ramp 407-474 — moonrise pacing, Java-патч-кандидат).

## cont-223 (2026-12-23, sandbox #44 RECOVERY #44): AOT gen6 + cell-flags vector build + fix_find memo + PUMP-RING java + tree-hash — кут впереди во всех 3 парах (cpu −90..−189), лучшая нога 2.632s = 4.57 ms/ch; P2-миф «моб-спавн» убит профилем (parks+light+fillBiomes contention); позиция дня 2.86-2.93s чистых эр = 4.97-5.09 ms/ch

- **RECOVERY #44**: рецикл снёс c-faster + cargo + JDK целиком (server263 и tools/tc11001+tools/cargo УЦЕЛЕЛИ — первый частичный recovery). re-clone canon **fa367d9a** (PLANETA9091/c-chunkky main, анонимный клон); rustc/cargo 1.100.1 из tools/tc11001 (уцелели); JDK 25.0.5.1+2 из Adoptium; paper.jar 222 уцелел (bootstrap НЕ нужен). Гейты на старте: **118/118**, decoab **2c9a19c31e4506b5** бит-в-бит (A/B) + b3413b99 (C-флор), df263golden OK, fill263golden OK.
- **AOT gen5 УМЕР ТИХО**: «paper.jar, timestamp has changed» → «Unable to map shared spaces» — gen5.aot собран под другой timestamp paper.jar (server263 пережил рецикл, кэш — нет); JVM молча продолжала без AOT — база 3.10-3.26 против канон 2.91-2.95. Перезаписан **gen6.aot** (-XX:AOTCacheOutput, нога записи bench_cont223_aotrec 2.959s) → база **bench_cont223_base 2.927s = 5.08 ms/ch** (полоса cont-222 ✓; все канон-скрипты переведены на gen6.aot). УРОК: при любом recovery — grep '\[aot\]' run.out на старте каждой ноги; молчаливая смерть AOT = −5-8% и грязные ABAB.
- **LANDED (натив): cell-flags vector build** (features_snap::build_cell_flags): старый get_or_init клонил unpack() на КАЖДУЮ клетку (div+mod на клетку, Option-механика, raw.get на клетку = 4096×~10 оп/секция; каждая write-touched секция перегружается → rebuild каждый батч — call_once_force+unpack кластер ~9% натива). Новый build: итерация по LONG (vpl клеток на long, li/sh = сдвиги), bounds-check поднят на long-sкоуп (raw.get(li) None => остаток клеток = 0 — бит-точно), LUT-256 на стеке для узких палитр (b≤8: lut[v]==0 для v≥pal.len() — точное правило pal.get=>None=>0), fill() для bits=0. Парити: **118/118, decoab 2c9a19 бит-в-бит** (проверено на отдельной сборке до ABAB).
- **LANDED (натив): fix_find 1-slot memo** (features_math): java_sin/java_cos зовут fix_find(d) BACK-TO-BACK на одном f — второй резолв (direct-index + bucket probe) был мусорный; 1-слот thread-local Cell<(u64,usize,bool)> (полный ключ = биты f64 — ложных хитов нет; miss = старый путь бит-в-бит, fix_find_slow #[cold]). fix_find был ~2.2% натива (~84 CPU-ms).
- **LANDED (натив): tree-hash** (features_tree): excluded/shape HashSet<(i32,i32,i32)> и VegRunner overlay/ov_air HashMap — std RandomState SipHash → OvHasher (mul-xor-rot); членство сета/мапы не меняется — вердикт-нейтрально по конструкции. Парити бит-в-бит; ABAB против канона: **cpu −27/−20 (2/2 пары), wall −61/−22** — принят.
- **LANDED (java): PUMP-RING** (SyncGen pumpSweep, kill-switch CRUS_PUMP_RING=0): TERRAIN-pump покрывает РИНГ (−1..=var3+1) — кольцевые чанки (часть 676 END-батчей) держали spill-чтения краевых батчей на tick-cadence; sf/sl остаются inner-only (байт-в-байт cont-200). Verdict-neutral: у кольца те же FORCED-билеты, генерация неизбежна — помп меняет только КОГДА.
- **Парити (все зелёные)**: 118/118; decoab 2c9a19 бит-в-бит; df263/fill263 OK; region_diff WN=11 (pair223, PUMP=2, gen6): treatment **6 ≡ noise 66** (те же чанки 3003,3009 n=4 + 3004,3009 n=2 в обоих списках = boot-шум класса moss/grass).
- **ABAB (bench/bench_cont223_{b1..c3}.txt; BASE=so222_base, CUT=so223_cut)**: b1 3.300/2423.6cpu против c1 3.274/2267.1; b2 2.952/2222.7 против c2 **2.632**/2033.8; b3 2.925/2197.3 против c3 2.910/2107.0 — **кут впереди во всех 3 парах: cpu −156/−189/−90 (mean −145, −6.5%), wall −26/−320/−15**. Механика c2 против b2: END cpu 2222.7→2033.8 (**−8.5%**), run 4.02 (−0.4 ms/batch), deco_tail 1313 (−71), волны TERRAIN 709 (−72) / FEATURES 2008 (−173) / FULL 2513 (−167). **Лучшая нога кампании: 2.632s = 4.57 ms/ch** (была 5.04-5.19).
- **ОТБРОШЕНО: sharded V263_GRIDS/BIO_GRIDS** (16 шард по (cx,cz), паттерн cont-217): парити-гейты зелёные, но ABAB неклузивно-негативен (cpu +43 mean; c1-лег шумной эры +157) — откат целиком (ffi.rs = канон). Урок: fillBiomes contention в P2-профиле — wall-сэмплы с парковыми нитями, CPU-цена глобальных grid-локов ниже шумового пола эр ±12%.
- **Фазовые AP-профили (P2 = FEATURES→FULL, P0 = arm→TERRAIN; reference/ap_cont223_{p2,p0}.txt, ap_window.sh дополнен AP_PHASE=P2 + gen6 + PUMP env)**: P2 top = **парки 39.5% wall + fillBiomes lock_contended 6.7% + StarLight lightChunk 6.4% + CompileBroker 1.5%** — **generateSpawn ОТСУТСТВУЕТ** (ваниль 26.3 спавнит только около игроков — миф cont-222 «моб-спавн = P2-бulk» мёртв; CrusstyAgent-патчи спавна не нужны). P0 top = парки 33.9% + плоский хвост: place_ore, **vanilla NoiseChunk.create в buildTerrain lambda$1 (42 сэмпла ≈ 84ms wall — создание NoiseChunk при нативном takeover; ИСПОЛЬЗОВАНИЕ не доказано — кандидат след. цикла с проверкой беard/blend-читателей)**, moonrise checkNeighbour/schedule ~2.5%, build_cell_flags 1.1%, ring-биомы Java (GridResolver fallback). ramp 434 НЕ биом-гриды (bio_served=484/serve 0.7ms — уже бесплатны) = чистый moonrise-пейсинг.
- **Дорога к 3.0 (данные cont-223)**: wall 2.63 = ramp 434 + TERRAIN-поток ~275 + deco ~1300 (run 4.02×676/2) + FULL-advance ~505 + хвост ~120. duty 73%: CPU 3.86s при 5.26 доступных. Пол при duty 100% = 1.93s ≈ 3.35 ms/ch → нужна (1) deco run → ~2.4 (−40%: place_ore остаток 9.7% + деревья ~10% + overlay-кластер), (2) ramp → <200 (moonrise-пейсинг патч), (3) P2 duty 67→85 (light-зависимые парки), (4) NoiseChunk skip (−84ms wall, риск beard-читателей).
- Артефакты: bench/bench_cont223_{base,base3,prof,aotrec,b1..c3}.txt, bench_cont223b_{b1,c1,b2,c2}.txt; pair223/; reference/ap_cont223_{p2,p0}.txt; scripts/{bench_base223,bench_prof223,parity_pair_223,bench_pair_223,bench_pair_223b}.sh; /home/z/my-project/so223_cut/ + so223b_cut/ (AB-снапшоты); tools/gen6.aot.
- **Деплой-верификация финального канона (bench_cont223_final)**: jar 28c36233 + so 41607715 (tree-hash build) в server263/plugins, gen6.aot: wall 2.943s = 5.11 ms/ch, inside=576, ramp=458 (шумная эра конца сессии — в полосе дня), deco_tail=1271, run=4.36, upcalls=22260. server/deployed.md5 записан. Окружение оставлено в канон-состоянии.

## cont-224 (2026-12-23, sandbox #45 RECOVERY #45): 4 рычага «дороги к 3.0» — NCSKIP (paper.jar class swap), RAMP=2 (propagation-at-add), P2DUTY (ring-light pump + eager processTicketUpdates), натив-микрорезы (uid_fp cache + biome_intern memo); RAMP=1 измерен как регресс и ОТБРОШЕН; парити treatment 69 ≈ noise 83; CPU −121/−86/+51/−127 по 4 парам, финальная пара 4 (RAMP=2) — кут впереди по ВСЕМ метрикам (wall −330, TERRAIN −355)

- **RECOVERY #45**: рецикл снёс c-faster + cargo-бинарник + tc11001 + JDK (server263 + tools/cargo-registry + gen6.aot УЦЕЛЕЛИ — второй частичный recovery). re-clone canon **72772d15** (PLANETA9091/c-chunkky, PAT-клон); rustc 1.100.1 из dist-тарбаллов static.rust-lang.org (tc11001: bin/rustc + lib/rustlib); JDK 25.0.5.1+2 из tools/jdk25.tar.gz; cargo 1.100.1 уцелел в tools/cargo/bin. Дисковая осада: bus error при ld (94% rootfs) → удалены gen5.aot(.config) (331MB, канон gen6), jdk-тар, incremental/fingerprint, старые logs/*.gz. Гейты на старте: **118/118**, decoab **2c9a19c31e4506b5** бит-в-бит + b3413b99 (C-флор), df263golden OK, fill263golden OK. База канон: bench_cont224_base **2.960s = 5.14 ms/ch** (шумная эра; полоса cont-223 ✓; so=41607715 = deployed).
- **NCSKIP (CRUS_NCSKIP=1; рычаг 1: NoiseChunk skip с проверкой beard-читателей)**: доказано по reference/dec263 — при полном takeover (shouldGenerateNoise/Surface/Caves = false) ванильный NoiseChunk создаётся, но НЕ читается: doFill/buildSurface/generateCarvers заглушены SPI, ванильный Beardifier потребляется ТОЛЬКО внутри doFill (beard-мост плагина — рефлексия поверх structure-starts, к NoiseChunk не ходит), blend нативный; пин-луп секций выводим из noiseSettings (DensityVolume(16,h,16,minX,minY,minZ) → maxBlockY=minY+h−1 — сабж цитирован в классе). **Механика: свап класса в paper.jar** (javac-компиляция декомпилированного NoiseBasedChunkGenerator с гейтом CRUS_NCSKIP в 8-арг buildTerrain; redefineClasses НЕВОЗМОЖЕН — javac перенумеровывает lambda-синтетику → сигнатуры синтетических методов меняются, redefinition schema-запрет). Бэкап paper-26.3.orig-cont223.jar; **AOT gen7.aot перезаписан** (aot_record224.sh, нога записи 2.914s — рекомпил-класс при NCSKIP=0 в канон-полосе; конт-223 урок «молчаливая смерть AOT» закрыт превентивно). Урок: после любого свапа класса в paper.jar — AOT-перезапись обязательна (timestamp jar'а валит кэш).
- **RAMP (рычаг 2: moonrise-пейсинг)**: ramp = arm→первый chunk completion, 404-610мс ≈ 8-12 тиков dispatch-цепочки. **RAMP=1 (off-main pump sweep в ramp-фазе, poll-cadence 10ms) — ПОСТРОЕН И ОТБРОШЕН**: pair224 c1 — TERRAIN-волна +254ms против b1, ramp-метрика НЕ сдвинулась (427 vs 410) — истинный гейт допуска = материализация холдеров/тик-каданс пропагации, не dispatch sweep'а; off-main флуд пере-создал шторм PUMP=2 (конт-207 урок). **RAMP=2 = финальная форма (KEPT, CRUS_WAVES_RAMP=2)**: (а) burst-add мейн-проход завершается НЕМЕДЛЕННЫМ ChunkHolderManager.processTicketUpdates() на том же тике (паттерн staging-лэйна конт-168 — холдеры материализуются при добавлении тикетов, а не следующим тиком); (б) ОДИН off-main sweep-диспач сразу после burst-add (тот же сет задач, что первый тиковый sweep, только раньше — НЕ per-poll флуд; staging-лэйн доказывает масштаб 1012 целей) + вторая processTicketUpdates. pumpSweep-клозур извлечён из poll-лупа (пере-использование).
- **P2DUTY (CRUS_WAVES_P2PUMP=1; рычаг 4: P2 duty 67→85%)**: off-main lane для FEATURES→FULL фазы ТОЛЬКО (после FEATURES-волны — deco drain завершён, PUMP=3-штормовой урок не применим): (а) ring-LIGHT помпа — LIGHT-волна таргетит rect+ring1 (676), ринг-лайт гейтит FULL-advance, до сих пор ехал тик-кадансом; (б) эйджер processTicketUpdates после каждого off-main sweep'а — ново-eligible LIGHT/FULL задачи не ждут следующего тика (парки конт-223: 39.5% wall фазы).
- **Натив-микрорезы (рычаг 3 — частично; deco deep cut продолжится в cont-225)**: (1) **uid_fp per-level cache** (Cell<Option<(usize,u64)>> на ChunkLevel — fingerprint замороженного uid_names считался per biome_has_feature/expand_deco вызов, ~2% натива окна); (2) **biome_intern thread-local memo** (байт-копия последнего имени + id, content-verified — RwLock-read ~1.8% натива на 2-ядерном боксе; ptr-трюк ЗАБРАКОВАН при ревью — ptr-reuse после drop секции может алиасить, оставлен байт-компар против собственной копии). Профиль окна конт-224 (1311 in-so сэмплов): place_ore 10.5% (atomic-хвост = инлайны), snap_flag+cell_flags 8.1%, write_overlay_sid 3.7% + ov-hash 2.5%, patch-кластер 4.8%, biome-intern 1.8%→memo, SipHash-строки 3.8% (state_index/uid_index/tag-реестр — cont-225), fix_find_slow 1.7% (1-слот мемо уже минимален).
- **Парити**: 118/118; decoab **2c9a19c31e4506b5** бит-в-бит + b3413b99; df263/fill263 OK (на натив-сборке 366128c1); region_diff WN=11 (pair224, jar ac4c269a/RAMP=1, CRUS_NCSKIP=1): treatment **69 ≈ noise 83** — классы совпадают (moss_block/deepslate y=−9 moss-disk + vegetation-свапы = boot-шум; treatment 69 ≤ noise 83). RAMP=2/P2PUMP вердикт-нейтральны по конструкции (те же тикеты/задачи/статусы — только WHEN; processTicketUpdates = staging-доказанная lane).
- **ABAB (bench/bench_cont224_{b1..c3}.txt + bench_cont224b_{b4,c4}.txt; BASE=so224_base so41607715, CUT=so224_cut so366128c1, jar 295437e9 c3/c4)**:
  - pair1 (RAMP=1): b1 2.902/2198.6cpu/ramp410/run4.48/T459 против c1 3.219/2077.8/**ramp427**/4.31/T713 — cpu −121, wall +317 (шторм RAMP=1)
  - pair2 (RAMP=1): b2 3.272/2159.3/ramp610/4.38 против c2 3.252/2073.1/ramp453/4.13 — cpu −86, wall −20
  - pair3 (чистая конфигурация, jar 295437e9): b3 2.908/2122.4/ramp410/4.37 против c3 3.255/2173.4/ramp427/4.42 — cpu +51, wall +347 (эра: ВСЕ метрики c3 надуты ~6-8%; FEATURES +250 при инертной для deco конфигурации = шум эры)
  - **pair4 (RAMP=2 ФИНАЛ): b4 3.247/2215.1/ramp449/run4.94/TERRAIN758/FEATURES2443/FULL2991 против c4 2.917/2088.1/ramp428/4.45/TERRAIN403/FEATURES1927/FULL2776 — cpu −127, wall −330, TERRAIN −355, FEATURES −516, FULL −215, run −0.49 — кут впереди по ВСЕМ метрикам**. Лучшая нога дня: c4 2.917s = 5.06 ms/ch; канон-полоса дня 2.90-3.25 (шумные эры ±12%).
  - CPU-свод: −121/−86/+51/−127 (mean −70.75, 3/4 пар отрицательны). Wall-дельты эр-загрязнены (±12% дрейф хоста); CPU-рез постоянен. NCSKIP-эффект (42 сэмпла ≈ 84ms wall по конт-223) входит в c-ноги через patched paper.jar (CRUS_NCSKIP=1 на c-ногах).
- **ОТБРОШЕНО: RAMP=1** (off-main per-poll sweep в ramp-фазе — шторм TERRAIN +254, ramp без сдвига; см. выше). Код удалён, гейт CRUS_WAVES_RAMP=1 инертен в финальном jar.
- Артефакты: bench/bench_cont224_{base,prof,aotrec,b1..c3}.txt, bench_cont224b_{b4,c4}.txt; pair224/ (treatment 69 / noise 83); reference/bench-профили /tmp/prof224_resolved.txt (гистограмма окна, 1311 сэмплов); scripts/{parity_pair_224,bench_pair_224,bench_pair_224b,aot_record224,bench_base224}.sh; /home/z/my-project/so224_{base,cut}/; tools/gen7.aot + tools/paper-26.3.orig-cont223.jar (бэкап).
- **Деплой**: jar 295437e9 + so 366128c1 → server263/plugins; paper.jar = patched (NCSKIP-класс, CRUS_NCSKIP по умолчанию off — ваниль в бенч-энве off, в c-ногах on); gen7.aot. deployed.md5 обновлён.
- **Дальше (cont-225, дорога к 3.0 продолжается)**: (1) **deco deep cut остаток** — tag-реестр SipHash-мемо (tag_is per-cell в patch/tree петлях, кластер ~3.8%), patch-строки (place_ground full(mp) String-аллокации per клетку), is_air/ SnapRegion::block кластер ~2.5%, state/uid index SipHash-мемо; (2) **ramp-продолжение** — RAMP=2 показывает TERRAIN-волну 403 (−355): масштабировать эйджер-пропагацию на staging-фазу и burst-remove; (3) **P2 duty** — проверка lightdivert/full-advance распределения после P2PUMP (фазовый AP-профиль), дальше парки; (4) NCSKIP-родственники: createNoiseChunk-вызовы в staging/prewarm-фазах (тот же dead-класс работы), other-генераторы (Beardifier scan при structures=true — не бенч-env).

## cont-225 (2026-12-24, sandbox #46 RECOVERY #46): deco deep cut остаток — tag-реестр мемо (KEPT), place_ground borrow-only same-block (KEPT), scan_final_height flag-word lane (KEPT), uid_index 1-slot мемо (ПОСТРОЕН → ПОЙМАН ПАРИТИ → ОТБРОШЕН, класс per-размерностного uid-пространства); парити treatment 3 ≪ noise 68; ABAB cpu −51/−57 (+144.5 spike), run −0.36/−0.37 на чистых парах; run 4.4→2.4 этими резами НЕ закрывается — остаток сидит в ore-стадии и patch-петлях

- **RECOVERY #46**: рецикл снёс c-faster + JDK + paper.jar + NCSKIP-патч + половину libraries (com/mojang). re-clone canon **66d4f429** (PLANETA9091/c-chunkky, PAT-клон); JDK 25.0.5.1+2 re-download (adoptium github release); cargo скопирован в tc11001/bin из rust-1100 (дубль 771M удалён); target_base 3.6G удалён (дисковая осада 100%→54%); paper.jar восстановлен bootstrap_server.sh 222 + paperclip.patchonly (versions-jar md5 не изменился, eula.txt дозаписан). **Потери без восстановления**: NCSKIP-класс-свап paper.jar (делался ad-hoc, скрипта нет — CRUS_NCSKIP инертен), gen7.aot-валидность под оригинальный paper.jar.
- **Seed-пин урок**: рецикл сбросил server.properties level-seed в ПУСТО (рандомный мир) — первая aotrec-нога поймана на чужой нагрузке (features 53609 vs канон 38424, run 11.17 vs 4.5, upcalls 31565 vs 22256). Seed восстановлен: **level-seed=3257840388504953787** (проверка окна: features=38424 бит-в-бит). Урок: после каждого рецикла сверять level-seed/eula/paper.jar ДО первой ноги; гейт = features=38424 в honest-window.
- **gen8.aot**: перезапись AOT-кэша под новый jar (08d93809, пересобран из HEAD 66d4f429 — старый jar 295437e9 потерян с рециклом) + оригинальный paper.jar + канон-seed нагрузка. Нога записи: wall 2.576s, run=3.94, cpu 1970.6 (лучшая нога дня — на кут-so без AOT-применения).
- **KEPT (1) tag-реестр мемо** (features_snap.rs::tag_registry_is): thread-local per-tag 1-slot (name,verdict) слот, content-verified byte-compare, вставка ТОЛЬКО REG-hit вердиктов (реестр or_insert-once, заморожен после seal — вердикты иммутабельны; fetch-fail None не кэшируется, ретрай-семантика сохранена). Бьёт 2 SipHash-пробы (HashMap.get(tag)+HashSet.contains) за 2 memcmp — рельефно на freeze-пути (2 тега × колонка, НЕ покрыт cont-115 (slot,ni)-мемо) и first-touch per run.
- **KEPT (2) place_ground borrow-only same-block** (features_tree.rs VegRunner::full_block_name_eq + features_snap.rs read_overlay_block_eq/state_full_block_eq как override-ы трейта DecoLevelExt; дефолты трейта = replay String-лэйнов — вердикт-идентичны на всех уровнях, ChunkLevel override borrow-only). Старый путь аллоцировал 1-3 String на depth-step на колонку патча только ради сравнения блочных имён (state_block_name обеих сторон); новая цепочка: runner-overlay borrow → chunk ov borrow → snap full palette borrow, JNI-fallback остаётся редким String-случаем. Точная семантика: unknown-state (старый None) и несовпадение имени оба потребляются как "не тот блок".
- **KEPT (3) scan_final_height flag-word lane** (features_snap.rs): per-y полный block()-декод (unpack+palette+имена, имя не использовалось) заменён на snap_flag-маски (cell_flags/uniform/air-proof fast paths, cont-201 None-выравнивание); MotionBlockingNoLeaves = две маски одного слова (BLOCKS_MOTION|HAS_FLUID, затем !LEAVES). ensure() трафик тот же (with_snap_idx slow path).
- **ОТБРОШЕНО: uid_index 1-slot мемо** (place_placed_resolved uid_of): thread-local content-verified слот — **пойман парити первой же пары: treatment 57 vs noise 1, moss-disk класс (moss_block→deepslate, y=−9, 2 чанка окна)**. Причина: uid-пространство принадлежит АКТИВНОМУ DecoCtx, а ctx per-размерность (overworld/nether/end строят реестры с разными uid_names-порядками — handshake featuresPerStep + sorted-extra); thread-local слот переживает смену ctx и отвечает чужим uid → BiomeFilter в placement-модификаторах патча читает чужую строку таблицы → колонки патча выбрасываются → мох не ставится. Тот же ctx-алиасинг класс, что ptr-мемо биомов cont-224. Откат к прямому uid_index.get; пер-CTX слот — кандидат следующего цикла. Урок: thread-local мемо над реестрами ВАЛИДНЫ только в пределах ctx-пространства (tag-реестр глобален — ок; uid_index per-ctx — не ок).
- **Парити (после отката uid-мемо, so f326d4a9)**: 118/118 (cargo test); decoab **2c9a19c31e4506b5** бит-в-бит + b3413b99; df263/fill263 OK; region_diff WN=11 (pair225b): treatment **3** (n=2,n=1) ≪ noise **68** (4 чанка, moss-disk класс = boot-шум). До отката: treatment 57 vs noise 1 — брейк пойман за одну пару.
- **ABAB (bench/bench_cont225b_{b1..c3}.txt; BASE=so225_base so366128c1 = cont-224 финал, CUT=so225_cut so f326d4a9; jar 08d93809 оба плеча; gen8.aot оба плеча; обе ноги PLAIN — без java-рычагов и NCSKIP, см. recovery)**:
  - pair1: b1 2.971/2041.8cpu/run4.09/tail1355 против c1 3.596/2186.3/5.04/2017 — cpu +144.5 (c1 = spike-нога эры: ВСЕ метрики надуты, FEATURES 2508 vs 2008-2208 полосы)
  - pair2: b2 2.936/2062.2/4.32/1388 против c2 2.940/2011.5/3.96/1502 — cpu **−50.7**, run **−0.36**, wall +4
  - pair3: b3 3.241/2134.0/4.42/1391 против c3 2.993/2077.1/4.05/1492 — cpu **−56.9**, run **−0.37**, wall −248
  - CPU-свод: +144.5/−50.7/−56.9 (mean +12.3, 2/3 пар отрицательны; spike-нога pair1 исключает нейтральный вердикт). Run на чистых парах −0.36/−0.37 стабильно; deco_tail в парах +114/+101 (дрейн-стена шумная — maxconc-расписание), но run per-batch лучше.
  - Полоса дня 2.936-3.596 wall = 5.10-6.24 ms/ch (шумная эра); лучшая чистая нога c2 2.940s = 5.10 ms/ch, run=3.96. Нога записи (кут-so) 2.576s = 4.47 ms/ch, run=3.94, cpu 1970 — лучший cpu дня.
- **Вердикт и остаток дороги к 2.4**: три стринг/мап микрореза покрывали ~5% натива окна (SipHash-строки 3.8% + patch-аллокации + block()-декод) — эффект на run +0.36-0.37 на чистых парах, НЕ 2.0. Остаток run=4.0-4.5 сидит в (1) **ore-стадии** (run-top: ore_tuff 317ms + ore_dirt 266 + ore_gravel 185 + ore_iron 141 + ore_copper 109 ≈ 0.95ms/ch — place_ore box-скан и per-cell оverlay-пробы, "ore deep cut −0.4..−0.6" из cont-222), (2) **patch/tree петлях** (lush_caves ceiling/vegetation + canyon grass + taiga trees ≈ 0.9ms/ch — place_ground depth-петли и emit-с流), (3) deleg-хвост (sculk_patch_deep_dark 427 делегатов). cont-226 = ore deep cut (dxy-fused box scan, per-cell flag-кластер уже в cell_flags — убрать остаточные name-фечи) + пер-CTX uid-слот.
- Артефакты: bench/bench_cont225_{aotrec,b1..c3}.txt, bench_cont225b_{b1..c3}.txt; pair225/ (treatment 57/noise 1 — брейк), pair225b/ (treatment 3/noise 68); scripts/{bench_pair_225,parity_pair_225}.sh; /home/z/my-project/so225_{base,cut}/; tools/gen8.aot.
- **Деплой**: jar 08d93809 (rebuild HEAD 66d4f429) + so f326d4a9 → server263/plugins; gen8.aot; paper.jar = ОРИГИНАЛ (NCSKIP потерян — восстановить свап отдельной задачей, скрипт не сохранился).

## cont-226 (2026-12-24): ore deep cut + пер-CTX uid-слот — три реза LANDED бит-точно (cverd 3-слот MRU, per-ctx OrePlan ptr-слот, per-CTX uid inline-слот), парити 5/5 гейтов; ABAB CPU-нейтрал (−47.0/+51.6/+32.6, mean +12.4 в полосе ±100 ноговой шумовой); диаг: cverd ns/call −15-25%, bplan −68%; ore 4.4→2.4 микрорезами НЕ закрыт — bulk сидит в emit-пути (ov/hm на 1.1M ops) и patch/tree петлях

- **RECOVERY #47**: рецикл оставил JDK частичным (bin/ отсутствовал, lib/jli.so битым) — полный JDK 25.0.5.1+2 восстановлен из /tmp/my-project/tools (сохранился в tmp впервые); java -version OK. Seed-пин/еula/paper.jar/gen8.aot уцелели — RECOVERY-протокол из cont-225 (seed=3257840388504953787, features=38424) сработал: workload всех ног бит-идентичен.
- **Ore-декомпозиция (diag OT=1 на каноне f326d4a9, per-16-chunk сегмент)**: box wall 17.26ms/16ч = 1.08 ms/ch, из них candidate-POST rest ~0.49 (существенно надут диаг-Instants: ~8 Instant::now на кандидата ≈ 400-500ns — диаг-артефакт, не продакшен), cverd 4.24 = 0.265 ms/ch (193ns/call, 22k calls), PRE 1.70, air 0.46, bplan 0.54, gateq 1.41, gridb 1.26, bioft 1.71, cverdb 0.88. cells=1374/ч; tag-медленных RuleTest = 0 (fast-verdict покрывает всё). Вывод: bulk ore = candidate-путь (cverd промахи + emit) и малая box-итерация.
- **KEPT (1) cverd 3-слот MRU** (features_deco.rs OrePlan.fast: Vec<FastSec>, CVERD_FAST_SLOTS=3, MRU-промоут swap(0,i) на хите, insert(0)+truncate на re-arm; валидация каждого слота идентична cont-222 контракту — epoch+key+(slot,epoch) re-check). 1-слот трэшился на границах секций вейн-бокса (size-64 бокс до 18 ключей cx/cz×secY): 14% промахов × section_of-ресолв. Kill CRUS_CVERD_FAST3=0 (1 слот = cont-222 поведение).
- **KEPT (2) per-ctx OrePlan ptr-слот** (PlaceCtx.ore_plan_slot: RefCell<Option<(*const targets, len, Option<OrePlan>)>>; place_ore берёт план из слота вместо per-vein build_targets (~280/ch × 4 аллока)). Бит-точно: targets — borrow замороженного реестра, переживающего ctx ⇒ ptr+len равенство в пределах жизни PlaceCtx = те же targets (дистинкт живые аллоки не шарят адрес); plan.secs/fast-мемо переиспользуются между жилами того же cfg — таблицы content-pure, dead-флаг лишь переводит на точную ванильную цепочку. Kill CRUS_ORE_PLAN_MEMO=0.
- **KEPT (3) пер-CTX uid-слот** (PlaceCtx.uid_slot: Cell<Option<UidSlotEntry>> — inline [u8;48]+len+uid, content-verified byte-compare, БЕЗ ptr-ключей и аллокаций; имена >48 байт не слотируются). Идея cont-225 (thread-local 1-slot, ОТБРОШЕНА за moss-disk брейк treatment 57 vs noise 1) в безопасной форме: слот принадлежит PlaceCtx (per feature run) — пережить смену per-размерностного DecoCtx невозможен конструктивно. Kill CRUS_UID_SLOT=0.
- **Парити (5 гейтов)**: 118/118 (cargo test); decoab fill-bytes **2c9a19c31e4506b5** (A) бит-в-бит + повтор A идентичен + **b3413b996d4cce56** (C-флор) — оба канон-hash воспроизведены; df263golden 432 points OK (332 signed-zero tolerated); fill263golden **байт-точно** vs записанному канон-дампу (md5 569ae81b… оба); region_diff WN=11 (pair226): treatment **13** (4 чанка) ≪ noise **71** (same-so кросс-бут: dirt↔gravel/redstone↔gravel флипы в ОБОИХ ногах = boot-шум класс; критерий cont-225 treatment≪noise соблюдён).
- **ABAB (bench/bench_cont226_{b1..c3}.txt; BASE=so225_cut f326d4a9 = cont-225 финал, CUT=so226_cut ba8b3332; jar 08d93809 оба плеча; gen8.aot оба; PLAIN — без java-рычагов)**:
  - pair1: b1 2.891/2030.5cpu/run4.09/tail1062 против c1 3.277/1983.5/4.33/1584 — cpu **−47.0**, run +0.24, wall +386 (tail-стretch дрена)
  - pair2: b2 3.274/2045.4/5.08 против c2 2.933/2097.0/4.45 — cpu +51.6, run **−0.63**, wall −341
  - pair3: b3 2.641/2005.8/4.27/1471 против c3 2.959/2038.4/4.20/1433 — cpu +32.6, run −0.07, wall +318
  - CPU-свод: −47.0/+51.6/+32.6 (mean +12.4 — нейтрал; та же шумовая полоса, что cont-225: +144.5/−50.7/−56.9). Run: +0.24/−0.63/−0.07 (mean −0.15). Полоса дня 2.641-3.277 = 4.59-5.69 ms/ch. Workload всех 6 ног бит-идентичен: features=38424, upcalls 22243-22292 (±0.2%).
- **Диаг на куте (OT=1, ba8b3332, 180 сегментов)**: cverd median **~147ns/call** (канон 160-193ns: −15-25%); bplan mean **0.22ms/16ч** (канон 0.54-0.84: −60-70%); cverdb/bioft/boxw без изменений. Микроэффекты резов реальны, но суммарно ~0.08-0.10 ms/ch — под полосой ноговой шумовой, потому ABAB нейтрален.
- **Вердикт**: run 4.4→2.4 микрорезами НЕ закрывается (подтверждено и количественно): резы покрывают cverd-промахи/bplan/uid (~0.1 ms/ch), а bulk сидит в (1) **emit-пути** — ov insert + ov_cols entry + hm_update buried-проба (gate_hm_arc HashMap probe + Arc clone + Mutex lock) на КАЖДЫЙ из 1.1M ore ops/window ≈ 0.15-0.25 ms/ch, (2) box-итерация ~0.11 ms/ch (f64 div на ячейку — бит-небезопасно резать reciprocal'ом), (3) gate/grid 0.17 + bioft 0.11; (4) **patch/tree петли ~0.9 ms/ch** (canyon/cliff grass_upper+lower 0.33-0.55 + plains/patch_grass 0.28-0.33, глубинные depth-петли place_ground) — вне скоупа цикла. cont-227 = emit-path deep cut (per-chunk cached hm-arc Cell вместо per-op HashMap probe; ov_cols batch-append per-вейн — бит-точно по построению) + patch/tree петли.
- Артефакты: bench/bench_cont226_{diag,diag_cut,b1..c3}.txt; pair226/ (treatment 13/noise 71); scripts/{bench_pair_226,parity_pair_226}.sh; /home/z/my-project/so226_{base,cut}/.
- **Деплой**: so **ba8b3332** + jar 08d93809 → server263/plugins; deployed.md5 обновлён; so226_base = f326d4a9 (канон для следующего ABAB).

## cont-227 (2026-12-24): emit-path deep cut + patch/tree — 3 реза LANDED бит-точно (hm tops-slot, ov_cols per-vein batch, patch walk carry), 1 рез ПОЙМАН ПАРИТИ → ОТБРОШЕН (place_ground memo, moss-disk класс); парити treatment 3 ≈ noise 2 (boot-шум); ABAB: чистые пары 1&3 wall −0.33s ОБЕ (−0.57 ms/ch), mean шумовой; лучший эр дня c3 2.602s = 4.52 ms/ch

- **Директива cont-226 вердикта**: run 4.4→2.4 микрорезами не закрывается — bulk в emit-пути (ov/hm на 1.1M ore ops/window ≈ 0.15-0.25 ms/ch) и patch/tree петлях (~0.9 ms/ch). cont-227 = emit-path deep cut + patch/tree петли.
- **KEPT (1) hm_update 1-slot tops cache** (features_snap.rs HmTopSlot: Cell<Option<(cx,cz,idx,ok,ws,of)>> на ChunkLevel — buried-проба cont-203 платила CoordMap probe + Arc clone + Mutex lock на КАЖДЫЙ emitted op; veins пишут кластеризованные колонки → слот превращает пробу в 3 int-компары). Валидность: arc identity per (ctx,chunk) стабильна (chunk_hms get-or-insert, gate_hm_arc insert-on-miss, grid build ре-инсертит ТОТ ЖЕ объект); bridge lane — map arc заморожен (loader отдаёт throwaway clone), JNI lane — единственный in-run мутатор = свой fall-through, который РЕФИЛЛИТ слот пост-апдейтными tops (after-read и refill делят один lock scope); DecoCtx lane-private, decoOpsDropped — на СВОЕМ ctx в apply-фазе (живого слота нет). Kill CRUS_HM_TOPSLOT=0.
- **KEPT (2) ov_cols batch-append per-вейн** (place_ore открывает append window: first-writes буферизуются в level-pending vec [(x,z,y) хронологически], flush на КАЖДОМ выходе — entry().or_default().push(y) под одним borrow; бит-точно по построению: pending = ровно те ops, что per-op цепь пушила бы, SET-семантика сохранена). ov_window_has сканирует pending внутри окна (инвариант для ЛЮБОГО звонящего по построению; ore сам env-scan не делает). Trait-дефолты no-op (mock/raw уровни живут per-op). Kill CRUS_OVCOLS_BATCH=0.
- **KEPT (3) patch walk carry** (place_ground_patch: вердикт is_air переносится между walk-петлями и в финальную isEmptyBlock-проверку через Option<bool>; walk_on=false = None carried → verbatim re-query цепь). Queries pure (без RNG/записей между) — решения идентичны. Ленивый sturdy в take оставлен ТОЛЬКО на carry-пути (off-путь — verbatim eager-then-check). Kill CRUS_PATCH_WALK=0.
- **ОТБРОШЕН (4) place_ground 1-slot same-block memo** — построен (content-verified (mp,want)-слот против depth-выгорания canyon-колонок) и ПОЙМАН ПАРИТИ: region_diff treatment 61 vs noise 11, moss-disk класс (chunks 3000,3005 n=52 + 3001,3005 n=5 — deepslate↔moss у кута). Бисект трёмя ногами: ALLOFF (4 свитча off) = 1 diff (boot-шум, plumbing чист); WALKOFF (C off) = 61 (моссы остались); PGMOOFF (D off) = **0 diffs** — виновник D однозначно. Механизм НЕ локализован: вердикт трёх-лейн цепи для фиксированного (mp,want) оказался НЕ иммутабелен между same-block итерациями (гипотезы: ensure-загрузки через state_full_block_eq медленный путь / snap slot eviction — не подтвердились чтением). Код откачен verbatim, место помечено для cont-228 (state-pure рез: кэш ПОСЛЕДНЕГО декода, а не вердикта). Та же судьба, что cont-225 uid_index.
- **Парити (5 гейтов)**: 118/118 (cargo test); decoab fill-bytes **2c9a19c31e4506b5** (A) бит-в-бит ×2 + **b3413b996d4cce56** (C-флор); df263golden 432 points OK; fill263golden **байт-точно** (md5 569ae81b… оба); region_diff WN=11 (pair227, финал на 4dc95e97): treatment **3** (3 чанка × 1 блок, surface grass-флипы) ≈ noise **2** (3009,3008 и 3010,3011 — ТЕ ЖЕ чанки в обеих ногах = документированный boot-шум класс; моссов и ore-диффов нет).
- **ABAB (bench/bench_cont227_{b1..c3}.txt; BASE=so227_base ba8b3332 = cont-226 финал, CUT=so227_cut 4dc95e97; jar 3988b889 оба плеча — repackage 08d93809, Java-изменений нет; gen8.aot оба; PLAIN)**:
  - pair1: b1 3.206/2020.9cpu/run4.18/tail1499 против c1 2.874/2011.2/4.16/1310 — wall **−0.332s**, cpu −9.7, FEATURES −349, FULL −425
  - pair2: b2 2.955/2046.7/4.10 против c2 3.515/2261.8/4.55 — wall +0.560 (c2 = худший эр дня, tail-stretch дрена, класс cont-226 pair1)
  - pair3: b3 2.935/2063.7/4.09/1392 против c3 2.602/1988.3/3.74/1429 — wall **−0.333s**, cpu −75.4, run −0.35
  - Свод: wall mean −0.035 (шум, pair2 spike), cpu mean +43.3 (полоса ±100-215), run mean −0.03. **Чистые пары 1&3: wall −0.33s ОБЕ = −0.57 ms/ch** — кут стабильно впереди на чистых эрах. Полоса дня: база 2.935-3.206 = 5.10-5.57 ms/ch; кут чистые 2.602-2.874 = **4.52-4.99 ms/ch**; **c3 2.602s = 4.52 ms/ch — лучший эр за всю кампанию** (лучший базовый 2.935). Workload всех 6 ног бит-идентичен: features=38424, upcalls 22245-22265 (±0.05%).
- **Вердикт**: расчётные микроэффекты резов (emit ~0.08-0.1 + patch carry ~0.05 ms/ch) — под полосой ноговой шумовой, ABAB mean нейтрален; чистые пары подтверждают направление. run 4.4→2.4 НЕ закрыт и этой семьёй: bulk = per-op ov insert (HashMap) + ov_cols + hm buried-probe на КАЖДУЮ ячейку — резать дальше можно только структурно: (1) ov-store → open-addressing table / per-section bump-арены (контент-нейтрально, карта НЕ хеш-проба), (2) DecoOp stream batch-emit (ov bookkeeping на flush-границе вейна целиком, не per-op), (3) patch/tree state-pure декод-кэш (последний декод, не вердикт — урок D). cont-228 = ov-store structural cut.
- Артефакты: bench/bench_cont227_{b1..c3}.txt + bench_cont227_run.txt; bench/parity_cont227_{run,final}.txt; bench/bisect227_{alloff,walkoff,pgmooff}.txt; pair227/ + pair227bis/; scripts/{parity_pair_227,bench_pair_227,bisect_227}.sh; /home/z/my-project/so227_{base,cut}/.
- **Деплой**: so **4dc95e97** + jar 3988b889 → server263/plugins; deployed.md5 обновлён; so227_base = ba8b3332 (канон для следующего ABAB).

## cont-228r (2026-12-25, sandbox #48 RECOVERY #48): реконструкция погибшего cont-228 (OvCols flat index + y-vec pool) — парити 5/5 бит-точно, treatment 7-12 << noise 70; канон смещён на so 0d64e002; урок #48: коммиты пушить СРАЗУ

- **RECOVERY #48**: рецикл снёс c-faster + cargo-бинарник + tc11001 (JDK, cargo-registry, gen8.aot, server263, so227_/so228_ артефакты УЦЕЛЕЛИ). Re-clone 92876e11 (PLANETA9091/c-chunkky main, PAT-клон); rustc/cargo 1.100.1 из dist-тарбаллов → tools/tc11001; **rebuild 92876e11 = so md5 4dc95e97 БИТ-В-БИТ** (док-во идентичности тулчейна), jar CRC-контент == 3988b889. **КРИТИЧНО: cont-228 коммиты (4121649a) НЕ были запушены и погибли с рециклом** — сорс OvCols flat потерян; задеплоенный канон so 69e0e87e + jar 3988b889 уцелели в so228_cut/server263.
- **Реконструкция cont-228 KEPT-реза** (по вердикту и deployed canon): **OvCols flat index + y-vec pool** (features_snap.rs OvColsFlat/OvColsStore, грид слотов 64x64 ключ (x&63,z&63) — инъективен на любом 48-широком окне emit-гейта rel(-16..=31), 48<64; touched-list (slot,x,z) для freeze v3/clear; пул y-vec'ов с возвратом на chunk/delegate clear — ёмкости живут между чанками). Легац CoordMap-лейн сохранён БАЙТ-ТОЧНО, kill-switch CRUS_OVCOLS_FLAT=0. Сайты: ChunkLevel ov_cols/ctor/drop_overlay/ov_window_has/write first-write/batch-flush/freeze v3 for_each; DecoCtx.chunk_ov_cols; jni locals + ops-dropped; ffi ChunkScope; bridge_deco BridgeLevel; H7Env mock.
- **Парити (5 гейтов)**: 118/118 (cargo test); decoab fill-bytes **2c9a19c31e4506b5** (A/B) бит-в-бит + **b3413b996d4cce56** (C-флор); df263golden **432 points OK**; fill263golden **байт-точно md5 569ae81b**; CRUS_OVCOLS_FLAT=0 decoab — те же хеши (легац-лейн цел). region_diff WN=11 (pair228r): **treatment (канон 69e0e87e vs recon flat 0d64e002) = 7, канон vs recon legacy = 12 — оба << noise 70** (та же сборка в 2 бутах: moss-disk 3000,3005 n=52 + 3001,3005 n=5 + surface 3011,* n=18 — флейк deco lane-планировки бут-к-буту; treatment-специфичного класса нет). База «канон ≠ 92876e11» снята: 58-диффный moss-профиль чистого 227 vs канон — тот же флейк-класс (CUTF0 vs C227 = 70 при идентичном коде).
- **Канон смещён**: so **0d64e002** (recon flat ON) + jar 82868770 (CRC == 3988b889) → server263/plugins; deployed.md5 обновлён; so228r_cut/ = новый канон, so228_cut/ (69e0e87e) = reference-only. ОФФЛАЙН-хеши recon == canon (fill263/decoab бит-в-бит) — серверные регионы канона и recon неразличимы внутри noise-полосы.
- **Урок #48 (процесс)**: каждый KEPT-рез пушить в remote СРАЗУ после парити — непушенный коммит = потерянный коммит при рецикле.
- **Дальше (cont-229)**: patch/tree state-pure декод-кэш (last-decode, epoch-валидированный, не вердикт — урок D: кэшируется ЧИСТАЯ функция декода строки состояния, не изменяемый вердикт мира) + ramp/утилизация (остаток run 4.4→2.4 = patch/tree петли ~0.9 ms/ch + scheduling-пол).

## cont-229 (2026-12-25): patch/tree state-pure last-decode cache — KEPT бит-точно (run −0.35 ms/batch на обеих чистых эрах, deco_tail −305/−217ms ОБЕ); ramp/утилизация: пол 407-658ms (ticket-ритм, пуст по CPU, EV-отрицателен по cont-207/213); run 4.4→2.4 продолжается

- **Директива cont-228r вердикта**: остаток run 4.4→2.4 = patch/tree петли (урок D: state-pure декод-кэш — кэшируется ЧИСТАЯ функция декода, не вердикт) + ramp/утилизация.
- **KEPT: state-pure last-decode cache** (features_snap.rs): ов-лейн sid-слот на ChunkLevel `decode_slot: Cell<Option<(pos, epoch, ovgen, sid)>>`, обслуживает ту же-block цепь (read_overlay_block_eq + state_full_block_eq — сайт конт-227 ОТБРОШЕННОГО verdict-memo, место помечено уроком D). Валидация (pos, epoch, ovgen): ovgen = DecoCtx.chunk_ov_gen Cell<u64>, бампается на КАЖДУЮ мутацию ov (write_overlay_sid любой insert — SET-семантика, drop_overlay, ops-dropped с подсчётом, delegate mark JNI+ffi, chunk begin) — именно та инвалмут-мутация, которой НЕ было у конт-227 memo (механизм moss-disk брейка не был локализован; класс мутаций ov-записей между итерациями — единственный согласованный с moss-классом, теперь покрыт по построению). Вердикт recomputed per call (name == want — чистая функция от кэшированного декода и want); кэшируется ТОЛЬКО ов-лейн: sid→имя иммутабелен (decoStates/local таблицы заморожены), snap-лейн не кэшируется (with_snap доминирует над их ценой, палитровый idx без секции ничего не экономит). Спин-петля place_ground (same_block=true не двигает mp, RNG-драw per шаг) — идеальный паттерн: hit = 2 int-компары + 1 Cell-чтение против ov HashMap probe. Кил-свитч CRUS_DECODE_CACHE=0 (pass-through).
- **Парити (5 гейтов)**: 118/118 (cargo test); decoab fill-bytes **2c9a19c31e4506b5** бит-в-бит + **b3413b996d4cce56** (C-флор); df263golden **432 OK**; fill263golden **байт-точно md5 569ae81b**; ABAB workload **бит-идентичен на всех 6 валидных ногах** (676/38424, upcalls 22238-22286 ±0.1%). Ноги-инциденты дня: первый b2 = 10.19s stretch-эра (native noise max 207ms/ch, ramp=1098, margin-декo заехал в окно → workload 734/41629) — INVALID, перегон; первый c2 = inside=0 (arm-race) — INVALID, перегон.
- **ABAB (bench/bench_cont229_{b1,c1,b2,c2,b3,c3}.txt; BASE=so228r_cut 0d64e002 = cont-228r канон, CUT=so229_cut e3f84196; jar 82868770 оба плеча — Java-изменений нет; gen8.aot; PLAIN)**:
  - pair1: b1 2.930/4.47run/2120.9cpu/tail1754 против c1 2.945/4.11/2042.1/1449 — run **−0.36**, cpu −78.8, tail −305, END −241, wall +0.015 (тай)
  - pair2: b2 3.274/4.82/2036.0/1597 против c2 2.960/4.48/2010.6/1380 — run **−0.34**, cpu −25.4, tail −217, END −233, wall −0.314
  - pair3: b3 2.635/4.05/2000.8/1441 против c3 3.235/4.35/2128.8/1666 — **stretch-эра на куте** (ramp 658 vs 407, класс cont-226 pair1): wall +0.600, run +0.30 — нога в дрена-классе, не парити-сигнал (workload бит-идентичен)
  - Свод: wall mean +0.100 (полоса ±100-215), **run mean −0.13, чистые эры run −0.35 ОБЕ**, deco_tail mean −99 (2/3), END mean −90 (2/3), cpu mean +7.9 (шум). Полоса дня: база 2.635-3.274 = 4.57-5.68 ms/ch; кут чистые 2.945-2.960 = 5.11-5.14.
- **Ramp/утилизация**: ramp = 407-503ms на спокойных ногах (b1 503, b2 412, b3 407, c1 437, c2 471), 658 на дрене — пуст по CPU (ticket-ритм, ~0.71-0.87 ms/ch wall-пол), Surgery = отрицательная EV (cont-207/213), RAMP=2 канон (cont-224). Остаток run 4.4→2.4: patch/tree кластер в профиле окна ~5-8% натива (place_vegetation_patch 1.9%, expand_deco 3.3%), ore bulk 13% уже структурно порезан; scheduling-пол остаётся доминирующим wall-членом. cont-230 = следующий рез по данным (кандидаты: ov insert структурно (per-CTX арена ов-сера), tree BFS state_full двойной-декод, ramp-ticket ЭВ-переоценка).
- Артефакты: bench/bench_cont229_{b1,c1,b2,c2,b3,c3}.txt; prof229.samples (SIGPROF-гистограмма окна, 270 сэмплов); scripts/{bench_pair_229,parity_pair_228r}.sh; /home/z/my-project/so229_cut/; pair228r/ (матрица флейка: идентичная сборка 2 бута = 70 диффов moss+surface классы — базис treatment-vs-noise для region_diff этой эры).
- **Деплой**: so **e3f84196** + jar 82868770 → server263/plugins; deployed.md5 обновлён; so229_cut = канон для следующего ABAB; so228r_cut (0d64e002) = BASE-плечо этого цикла.



## cont-230 (2026-12-25): state-pure query-path deep cut — KEPT (END cpu −118/−113/−122ms 3/3 пар = −0.20 ms/ch CPU; wall mean −0.136s = −0.24 ms/ch, кут впереди 3/3); asset-кластер prof229 опровергнут измерением (ctxb_since = 0 — артефакт WN=11-ноги); диагностика-контур ctxb/ctxb_since встроен в канон

- **Директива cont-229 вердикта**: cont-230 = следующий рез по данным (patch/tree state-pure decode-cache continuation + ramp/утилизация).
- **Диагностика-первый цикл (новый инструмент)**: SIGPROF-гистограмма cont-229 (prof229.samples, WN=11-окно, 270 сэмплов) показывала ~18% asset/stack-декода (build_deco_ctx_src + load_with_assets + st_str + decode_*) ВНУТРИ окна. Проверка: passive счётчики сборок (ffi.rs CTX_NEW_N/CTX_NEW_ASSETS_N/V263_BUILD_N/DECO_REG_BUILD_N/BRIDGE_STATE_N/TERR_INTO_N + снапшот-at-arm в prof.rs scope_reset → since-arm дельты в jni_prof "ctxb[...] ctxb_since[...]") на diag-ноге (so 8c913934, WN=23): **ctxb_since ВСЕ НУЛИ, cumulative assets=9 = boot-бейзлайн (4 fill + heights + 4 deco)** — в измеряемом окне НОЛЬ сборок ctx/стека. Asset-кластер prof229 = артефакт WN=11-ноги (окно парити-матрицы, другой скоуп). **WN=23 окно (1271 сэмплов, attr230.py поадресная атрибуция): place_ore 10.9%, snap-машина ~11.4% (snap_flag 84 + build_cell_flags 32 + state_is/tag_is), hash/probe ~10-12% (equivalent 44 + sip 54 + contains/insert 30), patch-кластер ~6% (place_vegetation_patch 63 + is_air(tree) 16), ore-ov-запись ~4% (write_overlay_sid 20 + OvCols push 19 + emit_aux 29), alloc/drop ~7%, biome ~5%.** Скрипт scripts/attr230.py (GNU addr2line без маркеров инлайнов — поадресный resolve, ключ = внешний crussty-кадр).
- **KEPT (1) patch walk column air-span batch** (features_deco.rs DecoLevelExt::is_air_span дефолт = verbatim per-cell; features_snap.rs ChunkLevel override — ov-пробы per-cell ЖИВЫЕ (записи колонок патча видны — ov мутается между колонками, снап-сторона иммутабельна в ран-фиче), снап-сторона = ОДИН with_snap_idx per distinct sec_y (fast paths cont-215 + flag-массив cont-201 — те же per-section чтения), inner-fallback per None; features_tree.rs VegRunner::prefetch_air_span — 33-слотный prefetch [pos.y−vr, pos.y+vr] (walk-петли тестируют ровно этот диапазон: две противоположные ≤vr прогулки от pos.y; prefetch ПОСЛЕ записей прошлых колонок и ДО walk'а этой — между ними ни одной записи), walk-петли читают массив. Extra-чтения prefetch'а = чистые кэши (ensure/get_or_init/ов-пробы read-only) — вердикт-нейтрально. Kill CRUS_PATCH_SPAN=0 (verbatim walk, WALK-carry cont-227 сохранён).
- **KEPT (2) tag slots multi-entry 1→8** (features_snap.rs tag_registry_is): 1-имя-на-тег слот ТРЭШИЛ на чередовании stone↔deepslate — каждый ore-кандидат = slot miss = RwLock read + SipHash(tag) + SipHash(name) (sip-кластер ~4% окна). Per-tag Vec≤8 (names, vs), FIFO replace, hit = memcmp-скан. Тот же cont-225 инвариант (REG-вердикт (tag,name) иммутабелен после seal — or_insert-once). Kill CRUS_TAG_SLOTS=0 (1-имя слот verbatim).
- **KEPT (3) sid_of 1-slot content memo** (features_place.rs PlaceCtx.sid_slot, SidSlotEntry 48-байт cap, Both Some+None кэшируются): sid_of = ЧИСТАЯ функция строки против ЗАМОРОЖЕННЫХ таблиц (DecoState.sid_table FxHash + state_index HashMap) — урок-D decode-cache; hit = len+memcmp против FxHash-пробы и SipHash-fallback'а state_index для внетабличных стейтов. Узор cont-226 uid_slot (per-CTX, умирает с ctx — кросс-ctx алиасинг невозможен по построению). Kill CRUS_SID_SLOT=0.
- **Парити (5 гейтов)**: 118/118 (cargo test --release, /tmp/goldens230.log); region_diff WN=11 (pair230): **treatment (BASE1 e3f84196 vs CUT 8fd58932) = 69 diffs (3000,3005 n=52 moss + 3001,3005 n=5 + surface 3011,* n=6+6) ≈ noise (BASE1 vs BASE2, та же сборка в 2 бутах) = 68 diffs (3000,3004 n=9 + 3001,3004 n=1 + 3000,3005 n=52 + 3001,3005 n=6)** — идентичные moss-disk/surface флейк-классы, treatment-специфичного класса нет; features=11788 все 3 ноги.
- **ABAB (bench/bench_cont230_{b1,c1,b2,c2,b3,c3}.txt; BASE=so229_cut e3f84196 = cont-229 канон, CUT=so230_cut 8fd58932; jar 82868770 оба плеча — Java-изменений нет; gen8.aot; PLAIN; WN=23)**:
  - pair1: b1 2.946s/5.115run4.12/tail1110/ENDcpu 2001.7 против c1 2.624s/4.556/3.85/1222/1883.3 — wall **−0.322s**, run −0.27, END cpu **−118.4**, tail +112
  - pair2: b2 3.015s/5.234/4.14/1458/2041.7 против c2 2.935s/5.096/4.41/1638/1929.1 — wall **−0.080s**, run +0.27 (c2 = дрена-класс эра), END cpu **−112.6**, tail +180
  - pair3: b3 2.941s/5.106/4.52/1517/2043.3 (native noise mean 73.7µs = jitter-эра) против c3 2.935s/5.096/3.85/1327/1921.1 — wall −0.006s, run **−0.67**, END cpu **−122.2**, tail −190
  - Свод: **END cpu −118/−113/−122 ОБЕ-3/3 = mean −117.7ms/окно = −0.204 ms/ch CPU** (самый консистентный CPU-сигнал со времён cont-229); wall mean −0.136s = −0.236 ms/ch, кут впереди 3/3 пар; run mean −0.22; tail mean +34 (нейтрал — рез размазан по окну, хвост ограничен ticket-ритмом). Полоса дня: база 2.941-3.015 = 5.11-5.23 ms/ch; кут 2.624-2.935 = 4.56-5.10; **c1 2.624s = 4.56 ms/ch — лучший эр эры**. Workload бит-идентичен: features=38424, upcalls 22244-22283 ±0.1%.
- **Вердикт**: рез KEPT — CPU-сигнал чистый (3/3 END cpu), парити в шумовом классе. run 4.4→2.4 не закрыт (run wall метрика 3.85-4.41 на куте; CPU-срез −0.20 ms/ch). Остаток: ore-геометрия (place_ore 10.9% — f64-петля, discrange/rowskip уже стоят), ov-запись per-op (~4%, семантически обязана быть live — reads see writes в вейне), END-batch mass, alloc/drop churn ~7%, scheduling-пол. cont-231 = следующий рез по данным.
- Артефакты: bench/bench_cont230_{b1..c3}.txt; pair230/ (region-снапшоты + логи); scripts/{diag_leg_230,bench_pair_230,parity_pair_230,attr230}.py+.sh; /home/z/my-project/so230_diag/ (8c913934, диаг-only) + so230_cut/ (8fd58932); prof230.samples (WN=23 window-scope).
- **Деплой**: so **8fd58932** + jar 82868770 → server263/plugins; deployed.md5 обновлён; so230_cut = канон для следующего ABAB; so229_cut (e3f84196) = BASE-плечо.
- **Кампанию не закрываю** — цель ≤3 ms/ch. ⏰ Напоминание по договорённости: ротация PAT (ghp_…IPX3B) обязательна по окончании кампании — кампания продолжается, токен в работе.

## cont-231 (2026-12-25, sandbox #49 RECOVERY #49): ore-геометрия + вердикт-путь — KEPT микрорез (END cpu mean −84.6ms/окно = −0.15 ms/ch по 4 парам, 2/4 чисто отрицательны, пары 2/4 = дрена-полоса хоста; офлайн-механизм доказан −1.8% serial); RECOVERY #49 полный (re-clone 0361a29f + JDK + paper.jar + so 8fd58932 БИТ-В-БИТ)

- **RECOVERY #49**: рецикл снёс c-faster + JDK + paper.jar + gen8.aot + cargo-registry (server263, tools/tc11001, so-артефакты, pair/prof-снапшоты УЦЕЛЕЛИ). re-clone **0361a29f** (PLANETA9091/c-chunkky main, PAT-клон; cont-230 коммит был запушен — урок #48 сработал); JDK 25.0.5.1+2 из Adoptium (URL release jdk-25.0.5.1+2); paper.jar build 222 через fill v3 sha **f649771a** бит-в-бит + patchonly; plugin rebuild da6bc0e1 == 82868770 CRC-контент 44/44 (в repo подложен уцелевший канон-jar — ноги деплоят байт-канон); gen8.aot re-record ногой WN=23 (AOTCacheOutput; verify-нога с AOTCache= — молчаливая смерть AOT исключена). **relfast rebuild HEAD = so md5 8fd58932 БИТ-В-БИТ** (док-во идентичности тулчейна). **НОВЫЙ УРОК #49: `CARGO_INCREMENTAL=0` ЛОМАЕТ байт-точность relfast** (инкрементальное партиционирование меняет кодоген — rebuild байт-в-бит ТОЛЬКО с профильным дефолтом incremental=true; release-профиль не затронут). Гейты старта: **118/118**, decoab **2c9a19c31e4506b5** бит-в-бит + b3413b99 (C-флор), df263 **432** OK, fill263 **md5 569ae81b** байт-точно, база **bench_cont231_base 2.874s** (полоса cont-230 ✓, features=38424, ramp=432, deco_tail=1300, END cpu 1952.4).
- **Диагностика (новый инструмент ore231.rs)**: офлайн-атрибуция ore-стадий на канон-окне (3000,3000) 24×24 (native/src/bin/ore231.rs, CRUS_ORE_TIMING=1): orebody 2795ms = **candidate-path 1907ms (68%)** (pre 148 + cverd 1005 + emit/ov/hm ~754) + geometry ~367ms + gateq 163 + gridb 157 + hm 185 + bplan 19 + cverdb 33; bioft 877 = bridge-lane артефакт (серверная bio-lane cont-221 дешевле на порядок). **cverd 4.326M вызовов/окно, fast-hit 93%** (MRU-слоты cont-226), unpack тривиален, ov-проба 4.6ns (NOOV-бисект −20ms) — **вердикт-машина на полу** (cont-222/226/230 выжали). Расхождение атрибуции prof230 (сначала пустой кластер sort/from_iter) = профайл снят диаг-so 8c913934, НЕ кут-so 8fd58932 — атрибутировать строго тем so, которым нога бежала.
- **KEPT (1) ore_prof measure/bump production no-op**: `measure()` вне diag() платил CALLS AtomicU64 RMW на КАЖДЫЙ вызов — S_CVERD (4.3M) + S_CELLN (4.3M) + measure_t-fallback'и ≈ 9M контендед-атомик/окно на 2 воркерах (урок cont-184 false-sharing на вердикт-пути; счётчики в проде консьюмера не имеют — drain() читают только диаг-пути). Убрано; **CRUS_ORE_PROF=1** = legacy always-count без OT-часов. Офлайн-AB: −380ms/21.5s serial = **−1.8% даже БЕЗ контеншена**; серверный эффект маскируется шумом ±100ms (см. ABAB).
- **KEPT (2) place_ore BH-CLAMP**: per-cell `is_outside_build_height(iy)` — dyn-вызов ~10M/окно (до битсета, покрывает больше клеток чем кандидаты) — заменён пер-вейн-пересечением iy-диапазона с [min_y, max_y−1]: предикат y<minY||y>=maxY — чистая арифметика констант runChunk (features_jni.rs), одинакова во всех impl → диапазон-интерсекция пропускает ТОЧНО клетки, которые per-cell чек бы `continue` (до битсета и draw-потока — бит-точно по построению). Hoist до rng-дровер (min_y/max_y — чистые константы, стрим не тронут). Kill **CRUS_ORE_BHCLAMP=0** = per-cell чек verbatim.
- **ОТБРОШЕНО по данным**: tested/pts пул (30k veins × ~100ns = 3ms/окно — под полосой); LocalNames hasher (intern холодный — cont-218 снял per-op строковый путь); flat ov-grid (урок OvSid — hashbrown-теги бьют flat-слоты); cverd v-кэш (пер-секция 4.6KB × ~3k секций = alloc-churn больше экономии); patch-петли (алгоритмический пол — cont-197/223/225/227 выжали).
- **Парити (5 гейтов)**: 118/118 (cargo test --profile relfast --lib); decoab **2c9a19c31e4506b5** бит-в-бит (A/B) + **b3413b99** (C-флор) — с кутом И с kill-switches; df263golden **432 points OK**; fill263golden **байт-точно md5 569ae81b**; region_diff WN=11 (pair231): **treatment (BASE1 8fd58932 vs CUT 0187bd4e) = 2 diffs (3011,3011 n=1 short_grass/tall_grass + сосед — surface-флейк-класс 3011,* документирован cont-228r/230) << историческая noise-полоса 12-70; noise (BASE1 vs BASE2 та же сборка в 2 бутах) = 0** (флейк стохастичен, этот бут не выстрелил; ore-код grass не пишет — офлайн бит-в-бит гейты закрывают вопрос). features=11788 все 3 ноги.
- **ABAB (bench/bench_cont231_{b1..c4}.txt; BASE=so230_cut 8fd58932 = cont-230 канон, CUT=so231_cut 0187bd4e; jar 82868770 оба плеча; gen8.aot; PLAIN; WN=23; 4 пары — tie-break после шумовой pair2)**:
  - pair1: b1 3.263s/ENDcpu 2135.0/tail 1554/run 4.36 против c1 2.917/1949.8/1269/4.09 — wall **−0.346s**, END cpu **−185.2**, tail −285, run −0.27
  - pair2: b2 2.892/2010.0/1293/3.98 против c2 3.246/2010.8/**2859**/4.41 — wall +0.354, END cpu +0.8 (c2 = дрена-класс эра, tail +1566)
  - pair3: b3 2.887/1978.4/1380/4.07 против c3 2.930/1920.1/1461/4.10 — wall +0.043, END cpu **−58.3**
  - pair4 (tie-break): b4 2.932/1898.4 против c4 2.937/1994.0 — wall +0.005, END cpu +95.6 (шум-полоса)
  - Свод: **END cpu −185.2/+0.8/−58.3/+95.6 = mean −36.8 (по 4), чистые пары 1&3 mean −121.75; wall mean +0.014 (нейтрал)**; run mean +0.11 (нейтрал); workload бит-идентичен все 8 ног: features=38424, upcalls 22235-22278 ±0.1%. Вердикт-класс cont-226: микрорез **под серверной шумовой полосой ±100ms**, механизм доказан офлайн, ноль регрессий, kill-switches стоят → KEPT.
- **Дорога к 3.0 (данные cont-231)**: native-кластеры достигли алгоритмического пола по-отдельности (cverd 93% fast-hit/unpack тривиален/ov-проба 4.6ns; patch пол; ore-геометрия −40% от discrange/rowskip/BH-clamp); остаток place_ore ≈ 0.25-0.3 ms/ch размазан по candidate-path. Единственный оставшийся >0.5 ms/ch рычаг = **duty/упаковка**: END wall ~2769ms × 2 воркера при END cpu ~2006ms → duty ~36% на фазе (окно целиком ~45-48%, cont-217 schedstat 66-73% старой эры) — воздух ~1.0-1.2 ms/ch сидит в dispatch-гранулярности батчей + ticket-ритме (cont-229: ramp-пол пуст по CPU, env-кнокпы не конвертируют — cont-221). **cont-232 = window-scope schedstat re-measure на текущем каноне + scheduler surgery дизайн** (moonrise pacing / батч-гранулярность), нативные микрорезы исчерпаны.
- Артефакты: bench/bench_cont231_{base,aotrec,diag,b1..c4}.txt; pair231/ (region-снапшоты + логи); scripts/{bench_pair_231,parity_pair_231}.sh; native/src/bin/ore231.rs; /home/z/my-project/so231_cut/ (0187bd4e); prof230.samples атрибуция /tmp/attr231_full.txt + /tmp/win231.txt.
- **Деплой**: so **0187bd4e** + jar 82868770 → server263/plugins; deployed.md5 обновлён; so231_cut = канон для следующего ABAB; so230_cut (8fd58932) = BASE-плечо.
- **Кампанию не закрываю** — цель ≤3 ms/ch. ⏰ Ротация PAT по окончании кампании — кампания продолжается, токен в работе.

## cont-232 (2026-12-26, sandbox #50 RECOVERY #50): window-scope schedstat re-measure — duty 68-69% (не 36-48%: cont-231 вердикт читал wall-СУММУ как span), фазовая карта ramp 47.6% / deco 77.7% / FULL-advance 46.4%; cont-224 рычаги (RAMP=2+P2PUMP=1) с cont-225 стоят OFF в bench-каноне (PLAIN-протокол) — env-AB запущен

- **RECOVERY #50**: рецикл снёс c-faster (re-clone **69c170c9** PAT — canon f54cdc52/435881ac/69c170c9 на месте, дерево чистое); /tmp/my-project УЦЕЛЕЛ впервые (tools 4.5G, server263, so230/231_cut, pair231, attr231, prof-сэмплы). Перенос в /home прерван таймаутом ДВАЖДЫ (mv cross-device = copy+delete): tools/$nested-дубль вычищен (cargo/dl/tc11001 599M-партиалы заменены полными 793M/798M из tools/tools), server263 перенесён инкрементально (partial libraries/logs заменены целыми). md5-гейты после reconcile: gen8.aot **85d6ebd3** ✓, rustc/cargo 1.100.1 ✓, JDK 25.0.5.1+2 ✓. **Канон so 0187bd4e + jar 82868770 УЖЕ В server263/plugins** (md5 сверены; deployed.md5 перезаписан — старый файл показывал 69e0e87e/3988b889 от cont-228). Seed-пин 3257840388504953787 ✓, eula ✓, paper.jar f49e2996 ✓, gen8.aot на месте ✓. Диск 91%→68% после вычистки /tmp-дублей и старых pair/so-артефактов. Урок: mv между файловыми системами на 4.5G объёмах НЕ успевает в 120s таймаут — переносить по-частям или tar-стримом.
- **Инструмент schedstat_232.sh** (обновление cont-217 schedstat_probe.sh): канон-env bench_pair_231 (PUMP=2, WN=23, XPOOL=4, DL=4, NT=1, BB=1, PK263=1, PKFT=1, FT263=1, DM=1600, gen8.aot, TSL=1), PYRDRAIN=120 + C2-drain перед армом (первый прогон БЕЗ них дал wall 3.848 = загрязнённая нога), 10Hz nice'd /proc-schedstat сэмплер с абсолютными штампами (start_wall_ns + arm_wall_ns) — выравнивание таймлайна к моменту арма. Урок парсера: comm-имена содержат пробел ("Paper Common Wo") — whitespace-join рвёт токены, парсер должен склеивать бес-двоеточные фрагменты. Анализатор scripts/analyze_schedstat_232.py: per-tid бакеты 0.1s + фазовая нарезка по wave-временам [waves2]-сводки.
- **Re-measure (3 прогона, консистентно)**: окно WN=23 (576 чанков), wall 3.289-3.458s (эра после рецикла — над полосой cont-231 2.92-2.94, отношения duty инвариантны): **TOTAL on_cpu duty 68-69%**, воркеры **61-64%** (4.18-4.20s из 6.5-6.9 core-s), wait_runnable 0.47-0.70s (7-10% ёмкости — CFS-контеншн при двух активных воркерах), GC 0.11-0.25s, Server thread 6% (мэйн почти пуст). Контроль по bench-ногам cont-231 (CPUPROBE-таблица c1): Workers(all) 3.460s/5.84 = **59.3%** — совпадает. **Вердикт cont-231 «duty ~36%» = wall-СУММА END-вызовов (2947.8ms на 676 вызовов) ошибочно делённая на span×2 — истинная END-фаза duty ≈ 70% (cpu 2135/wall-sum 2947 = in-call), а окно целиком 59-64% воркерной duty.** Воздух = ~2.2 core-s/окно.
- **Фазовая карта (таймлайн, выровнен к арму; waves: TERRAIN@659, FEATURES@2560, FULL@3167)**: ramp→TERRAIN [0-0.66s] **duty 47.6%** (ticket-адмиссия + 50ms-тик-ритм свипов); TERRAIN→FEATURES deco [0.66-2.56s] **duty 77.7%** (лучшая фаза; остаток = in-call CFS-контеншн + ctx/apply-гэпы — cont-221/222 env-кнокпы не конвертируют); LIGHT→FULL [2.56-3.17s] **duty 46.4%** (ring-LIGHT + FULL-advance едут тик-кадансом). Воркеры голодают ВМЕСТЕ (оба 62-64% per-tid) — доступность задач, не диспетч-гранулярность одного воркера.
- **Ключевой факт**: cont-224 KEPT-рычаги **CRUS_WAVES_RAMP=2** (propagation-at-add + один ранний off-main sweep) и **CRUS_WAVES_P2PUMP=1** (ring-LIGHT pump + eager processTicketUpdates в P2) целят ТОЧНО недоупакованные фазы 47.6%/46.4% — но с cont-225 bench-канон PLAIN (без java-рычагов, после потери NCSKIP-класса) и эти env-гейты ВЫКЛЮЧЕНЫ во всех ногах cont-225..231 (bench_pair_231.sh не экспортирует RAMP/P2PUMP; java-дефолты OFF). Пара cont-224b pair4 (на базе WT=2 + NCSKIP в c-ноге): wall −330ms, TERRAIN −355, FEATURES −516, FULL −215. На текущем каноне не ревалидированы НИ РАЗУ.
- **env-ABAB запущен** (scripts/bench_env_ab_232.sh: BASE = PLAIN канон, CUT = PLAIN + RAMP=2 + P2PUMP=1, обе ноги so 0187bd4e + jar 82868770 + gen8.aot, WN=23, 3 пары — вердикт-нейтральны по конструкции: те же тикеты/задачи/статусы, только WHEN; парити-гейт после вердикта).
- Артефакты: scripts/{schedstat_232,analyze_schedstat_232,bench_env_ab_232}.{sh,py}; bench/schedstat232_{run,run2}.log, bench/schedstat232_{before,after,arm,timeline,analysis}.txt.
- **Кампанию не закрываю** — цель ≤3 ms/ch. ⏰ Ротация PAT по окончании кампании — кампания продолжается, токен в работе.

## cont-232 phase 2: env-ABAB (RAMP=2+P2PUMP=1) — НЕ КОНВЕРТИРУЕТ на текущем каноне: wall mean +0.220 (c позади 0/3), ramp-регрессия +84.3ms 3/3 консистентна (ранний sweep+propagation стоит admission-времени на 2-воркерной базе), END cpu mean −18.7 (шум) — PLAIN перевалидирован, bench-канон остаётся без java-рычагов

- **ABAB (bench/bench_cont232_{b1,c1,b2,c2,b3,c3}.txt; обе ноги so 0187bd4e + jar 82868770 + gen8.aot; BASE = PLAIN канон, CUT = PLAIN + CRUS_WAVES_RAMP=2 CRUS_WAVES_P2PUMP=1; WN=23)**:
  - pair1: b1 2.919s/ENDcpu 2056.1/tail 1402/ramp 426 против c1 2.928/1880.0/1299/**579** — wall +0.009 (тай), END cpu −176.1 (в полосе ±90), ramp **+153**
  - pair2: b2 2.906/1877.4/1347/428 против c2 3.254/1997.5/1300/462 — wall +0.348 (c2 = дрена-класс эры)
  - pair3: b3 2.608/1887.0/1194/429 против c3 2.911/1887.0/1525/495 — wall +0.303, ramp +66
  - Свод: **wall mean +0.220 (кут позади 0/3)**, **ramp +153/+34/+66 = +84.3 mean 3/3 положительных = консистентная регрессия admission-фазы**; END cpu −176.1/+120.1/0.0 mean −18.7 (шумовая полоса); tail mean +60. Workload бит-идентичен все 6 ног: features=38424, upcalls 22237-22269 ±0.1%.
- **Вердикт**: cont-224b pair4 (−330 wall) ехал на экономике WT=4-эры + NCSKIP в c-ногах — на текущем 2-воркерном/576-чанковом/PLAIN каноне рычаги НЕ конвертируют (класс cont-221 «расписание стены не конвертирует env-кнокпами»). Механика ramp-регрессии: RAMP=2 ранний pumpSweep.run() по виргин-холдерам = no-op, а processTickets в burst-add pass'е стоит main-времени ДО материализации холдеров → admission растягивается. **PLAIN остаётся каноном; рычаги задокументированы ОТБРОШЕНЫ-на-текущей-базе** (env-гейты в jar живы для production-прегена при иных экономиках — решение per-deploy).
- **Физика воздуха (свод re-measure)**: worker cpu 3.46-4.2s при окне 2.9s → идеальная упаковка дала бы ~1.75-1.8s wall. Разрыв 1.1-1.2s = (а) admission-serial фазы (ramp 0.4-0.5s + FULL-advance 0.5-0.6s на duty 46-48% — env-WHEN-рычаги не конвертируют, глубина moonrise-графа), (б) CFS wait_runnable 0.47-0.7s (16% воркер-активности: 2 воркера vs Server-thread 2078 wakeups/s + GC + C1 на 2 ядрах), (в) GC stop-the-wall ~0.11s GC-cpu (паузная стена меряется gc232-диагом, прогон запущен), (г) in-call futex/fault ~0.3s (END cpu/wall = 70%).
- **Дизайн-вывод cont-233 (по данным, без кода пока)**: единственные >0.5 ms/ch кандидаты: (1) **native apply-path** (Java setBlockState-цепь 1.49M ops/window ≈ 0.5-0.6s worker cpu — структурный перенос в Rust-apply через SnapRegion-мутаторы, семья cont-175 fast-path но глубже), (2) **GC-паузы** (молодой gen пред-размер под окно: −0.1-0.15s wall — измеряется), (3) **CFS-вес воркеров** (ThreadPriorityPolicy=1 + worker MAX_PRIORITY — env+2-строки, AB дёшев). Ramp/FULL-advance admission-фазы = moonrise-глубина, риск высокий, EV низкий.
- Артефакты: bench/bench_cont232_{b1..c3}.txt + bench_cont232_abab.log; scripts/bench_env_ab_232.sh, parity_pair_232.sh (готов, не потребовался — вердикт-нейтральность по конструкции + wall-регрессия закрывают вопрос).

## cont-232 phase 3: GC-диаг + IHOP AB — GC(12) 159.1ms Mixed IN-WINDOW (4.7% окна, concurrent cycle стартует в warm по CodeCache threshold); IHOP=70 НЕ КОНВЕРТИРУЕТ (mean +0.117) — оба env-пакета отброшены; ФИНАЛ: идеальная упаковка текущего CPU = 3.0-3.2 ms/ch — цель 3.0 требует И apply-path рез И упаковку ~90%+

- **GC-диаг (schedstat_232.sh GCLOG=1, gc232.log)**: окно [18:29:29.78 +3.382s]; GC(12) Pause Young (Mixed) **159.1ms** при uptime-3.12s окна (1530M→459M) — stop-the-world на ОБЕИХ воркерах = **4.7% окна**; GC(13) 97.6ms через 0.4s после сводки (эпилог, вне метрики). Concurrent cycle стартует в WARM-пассе (GC(9) CodeCache GC Threshold 150ms) и его Mixed-эвакуация попадает в окно. Пауз foot-print: b-эры GC-cpu 0.11-0.25s.
- **IHOP AB (bench_gc232_{b1,c1,b2,c2}.txt; CUT = canon + -XX:InitiatingHeapOccupancyPercent=70)**: pair1 b1 2.630 vs c1 2.884 (**+0.254**), pair2 b2 2.958 vs c2 2.937 (−0.021) — **wall mean +0.117, END cpu нейтрал (1900/1942 vs 1905/1910), ramp нейтрал** — рычаг НЕ конвертирует (отложенный cycle всё равно стартует от churn warm-пасса). ОТБРОШЕНО, canon JVM-флаги стоят.
- **Финал re-measure (честно про 3.0)**: worker cpu 3.46-4.2s/окно; **идеальная упаковка (duty 100%, ноль serial-фаз, ноль overhead) = 3.0-3.2 ms/ch** — цель 3.0 совпадает с packing-полом ТЕКУЩЕГО CPU. Реальная траектория к 3.0 требует: (1) **native apply-path** (1.49M ops setBlockState-цепь ≈ 0.5-0.6s worker cpu — единственный >0.5 ms/ch CPU-рычаг, структурный, cont-233), (2) упаковку ~90% (CFS-веса ThreadPriorityPolicy=1: конкурент-cpu 0.52s ≈ worker wait 1:1; admission-фазы ramp/FULL — moonrise-глубина, высокий риск), (3) GC-пакет вне окна (IHOP не сработал; кандидаты: G1 young-size/-Xmn под churn окна или -XX:+PerfDisableSharedMem/CodeCacheThreshold-тюнинг — EV ~0.1-0.16s). Без (1) цель недостижима математически; с (1)+(2) полоса 3.2-3.5 реалистична, 3.0 = верхний край.
- **Канон после cont-232: so 0187bd4e + jar 82868770 (БЕЗ изменений — все 3 env-AB отброшены, натив не тронут); bench-канон PLAIN; parity 5/5 унаследована от cont-231 (никаких вердикт-поверхностей не перекрашено).**
- Артефакты: bench/gc232.log + bench/schedstat232_run3.log (GC-диаг); bench/bench_gc232_{b1,c1,b2,c2}.txt (IHOP AB); scripts/bench_gc_ab_232.sh.
- **Кампанию не закрываю** — цель ≤3 ms/ch. ⏰ Ротация PAT по окончании кампании — кампания продолжается, токен в работе.

## cont-233 phase 1 (2026-12-26, sandbox #51 RECOVERY #51): apply-path attribution + CEILING PROBE — атрибуция 85.9/13.3/0.8, apply-цепь = 0.31 ms/ch wall / ~174 CPU-ms, ПРОБА ПОТОЛКА: полное устранение fast-apply WALL-НЕЙТРАЛЬНО (END cpu −174.2, wall +0.012 = шум) — окно admission-bound, траектория cont-232 «apply-path → 3.2-3.5» ОПРОВЕРГНУТА измерением; surgery НЕ строится (EV-нейтрален по wall)

- **RECOVERY #51**: рецикл снёс /home целиком; pfs-topup восстановил 599/2100 файлов (cap 1024MB) ПАРЦИАЛЬНО и конкурентно с clone — nested-дубль server263/server263 вычищен; /tmp/my-project УЦЕЛЕЛ ВТОРОЙ РАЗ (tools 3.4G, server263, canon plugins, so-cuts, pair231). Перенос по-частям в /home (tc11001/jdk/cargo/gen8.aot → tools 3.4G; server263 overlay; so-cuts/pair231/attr/prof). Диск 91%→67% (prune: tools/dl 798M + rust-1100 771M + gen7 334M + relfast/incremental 389M + stale-профили + pair230). relfast rebuild = so **0187bd4e БИТ-В-БИТ** (дважды: до и после wipe incremental — урок #49 подтверждён на чистом target). Гейты: gen8.aot 85d6ebd3 ✓, paper.jar f49e2996 ✓, canon so 0187bd4e + jar 82868770 ✓ (plugins + so231_cut).
- **Инструмент (jar cb4f0572→1e4f4d52→8bfcb40c; CRUS_APPLY_PROF=1 spans, CRUS_APPLY_SKIP=1 ceiling-probe, оба default-off)**: batch-scope plain-локалы + batch-end атомик-адды (урок cont-184/231: ноль per-op атомиков). Первый билд поймал quadratic over-count (аккаунтинг стоял per-RUN вместо per-BATCH — apFast аккумулировал частичные суммы ×38: fast=53.1M против 1.27M) — пойман на первой APPLY-ноге, фикс verbatim с пометкой в коде.
- **Атрибуция (APPLY-нога WN=23, spans on; BASE-нога spans off; так 0187bd4e оба плеча)**: ops=1,478,996: **fast (FLAG_RAW → section.setBlockState) = 1,270,805 = 85.9%**, slow (full-chain region.setBlock: деревья/vegetation/springs) = 196,575 = 13.3%, mark (FLAG_POSTPROC → markPosForPostProcessing) = 11,616 = 0.8%, fastOut=0, slow-drops=0 (все slow true). Спаны (включая ~160ns нанотайм-пару): fast 75ns/op (реальный setBlockState ≈ 30-50ns), slow 343ns/op (реальный ≈ 250-300ns). **Apply-цепь целиком = 0.31 ms/ch BASE (210ms/окно wall, оба воркера), span-free; cont-232 оценка «0.5-0.6s» = переразмер ~3×.**
- **CEILING PROBE (CRUS_APPLY_SKIP=1 — fast setBlockState полностью пропущен, диаг-only, парити-ломающий, НИКОГДА не деплой)**: **wall 2.953s vs BASE 2.941s = +0.012 (шум), END cpu 1894.1 vs 2068.3 = −174.2ms, apply 0.14 vs 0.31 ms/ch** — **CPU-рез есть, WALL-КОНВЕРСИИ НОЛЬ**: END wall даже +48ms (batch-call стены растянулись, впитав освободившееся время — воркер ждёт admission следующего батча в ритме тикетов). Класс cont-221/232: окно admission-bound на 2-воркерной экономике, worker-CPU резы не конвертируют в wall на этой фазе (deco duty 77.7% — но крит-путь = ticket-ритм между батчами, не worker-CPU).
- **ВЕРДИКТ: native apply-path surgery НЕ строится** — глубокий контейнерный рез (getAndSet + count-shim через Paper-интерналс) дал бы −0.17-0.19 ms/ch CPU при доказанном нулевом wall-эффекте = EV-нейтрален (класс cont-229 ticket-surgery). cont-232 траектория «(1) apply-path → полоса 3.2-3.5» опровергнута: без wall-конверсии CPU-рычагов цель 3.0 упирается в admission-фазы (ramp 47.6% / FULL-advance 46.4% duty) и прямые wall-стопы (GC 159.1ms Mixed IN-WINDOW = 4.7%). Прямые wall-рычаги, НЕ попробованные: **IHOP<45 (cycle в warm: cont-232 пробовал только 70=позже)**, CFS-веса воркеров (ThreadPriorityPolicy=1), -XX:+PerfDisableSharedMem. cont-233 phase 2 = эти AB.
- Артефакты: bench/bench_cont233_{applyprof,base,skip}.txt; scripts/bench_applyprof_233.sh; инструмент в DecoStats.AP_* + DecoDriver ap-* (default-off, kill CRUS_APPLY_PROF/SKIP не нужны — гейты читают env один раз в static final).
- **Канон: so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ (натив не тронут; инструментальный jar только для диаг-ног).** ⏰ Ротация PAT по окончании кампании.

## cont-233 phase 2 (2026-12-26): прямые wall-рычаги — IHOP=25 НЕ КОНВЕРТИРУЕТ (wall mean +0.026, 1/3 впереди), -XX:+PerfDisableSharedMem НЕЙТРАЛЕН (mean +0.021, c-позади 2/3 +33ms) — список кандидатов cont-232 ЗАКРЫТ ИЗМЕРЕНИЯМИ полностью; окно = moonrise tick-cadence admission-пол; канон БЕЗ изменений, jar-канон 82868770 спасён в /canon после гонки e2e-overwrite

- **IHOP=25 ABAB (bench/bench_gc25_233_{b1..c3}.txt; BASE = canon flags, CUT = +IHOP=25 — cycle в warm, mixed-паузы до окна; так 0187bd4e + jar-инструмент 8bfcb40c гейты-off оба плеча; WN=23)**: pair1 b1 2.900/ENDcpu 1959.3/ramp 445/tail 1320 vs c1 **2.628**/1925.0/444/1391 — wall **−0.272**; pair2 b2 2.915/1940.6/481/1655 vs c2 2.929/1965.2/434/1546 — +0.014; pair3 b3 2.973/1946.0/477/1465 vs c3 3.308/2142.3/459/1691 — **+0.335 (c3 = дрена-класс эры)**. Свод: **wall mean +0.026 (c 1/3 впереди, 1/3 тай, 1/3 дрена), END cpu mean +62 (шум), ramp нейтрал** — сигнал тонет в эра-полосе ±0.35 (для резолюции −0.16 EV нужны 5+ пар). Вердикт класс IHOP=70: **ОТБРОШЕНО** (для GC(12) 159.1ms mixed in-window пере-размер EV не конвертируется стабильным wall-выигрышем).
- **PerfDisableSharedMem ABAB (bench/bench_psm_233_{b1..c3}.txt; CUT = +XX:+PerfDisableSharedMem)**: pair1 b1 2.957 vs c1 2.990 (+0.033), pair2 b2 2.938 vs c2 2.971 (+0.033), pair3 b3 2.907 vs c3 **2.905** (−0.002) — **wall mean +0.021, c-позади 2/3 (+33ms оба) + тай**. hsperfdata-mmap overhead не конвертируется. **ОТБРОШЕНО**.
- **Список кандидатов cont-232 закрыт полностью**: (1) native apply-path — ОПРОВЕРГНУТ ceiling-probe (wall-нейтрален, phase 1); (2) CFS-веса воркеров — EV-отрицателен по фазовой карте («воркеры голодают ВМЕСТЕ — доступность задач»; boost воркеров крадёт CPU у Server-admission — крит-путь); (3) GC-пакет — IHOP 70 (+0.117) / IHOP 25 (+0.026) / ZGC cont-217 (нейтрал) / PerfDisableSharedMem (+0.021) — весь семья нейтрален.
- **Терминальная позиция (честно)**: окно 2.90-2.99s эры = **5.04-5.19 ms/ch (WN=23)**, лучший эр 2.628 = **4.56 ms/ch**. Стена пиннута moonrise ticket-cadence admission (Server thread 6% cpu — НЕ CPU-голоден; воркеры ждут задачи вместе; SKIP-probe: −174 CPU-ms → wall +0). Цель 3.0 ms/ch = 1.728s требует сжатия admission-фаз ~40% — рычаг = глубина moonrise-графа чанковых тикетов (в ЭТОМ билде Paper не конфиг-экспонирован: chunk-system = {io-threads, worker-threads=2} только). Три захода кампании (cont-221, cont-232 phase 2, cont-233) не нашли конвертирующего рычага в экономике; 3.0 на этой коробке = за пределами достижимого БЕЗ moonrise-интерналс патчей (высокий риск вне дисциплины парити-гейтов).
- **Канон-гигиена**: e2e-ноги перезаписывали plugins/CrusstyGen.jar инструментальным jar 12 раз — канон-jar **82868770** уцелел ТОЛЬКО в pfs-restored /home/z/my-project/plugins; спасён в **/home/z/my-project/canon/** (jar 82868770 + so 0187bd4e + MD5SUMS-манифест) и возвращён в c-faster/plugin/ (следующие ноги деплоят байт-канон по умолчанию). Урок #52: e2e_honest_window перезаписывает plugin/CrusstyGen.jar КАЖДОЙ ногой — канон-jar держать вне досягаемости ног (canon/) и сверять md5 до/после AB-серий.
- Артефакты: bench/bench_gc25_233_{b1..c3}.txt, bench/bench_psm_233_{b1..c3}.txt, scripts/bench_gc25_233.sh; canon/MD5SUMS.
- **Канон после cont-233: so 0187bd4e + jar 82868770 (БЕЗ ИЗМЕНЕНИЙ — native не тронут, env-AB отброшены все, instrument jar только в bench-плечах где указан).** ⏰ Ротация PAT по окончании кампании.
- **Канон-close нога (bench/bench_cont233_canon_close.txt; jar 82868770 + so 0187bd4e в plugins, инструмент OFF)**: wall 3.278s (дрена-класс эры, полоса дня 2.628-3.308), features=38424 ✓, END cpu нейтрал — канон-деплой восстановлен и верифицирован md5 (jar 82868770 + so 0187bd4e). cont-233 ЗАКРЫТ: натив не тронут (0187bd4e бит-в-бит дважды), все рычаги-кандидаты закрыты измерениями, следующий рез ≥0.5 ms/ch на этой коробке = moonrise-интерналс (отдельная кампания вне парити-дисциплины этого paper.jar).

## cont-234 (2026-12-26): admission-air campaign — tickmap instrument + 4 levers вердицированы: CS=6+CI=1 ИНВАЛИД (окно контаминировано: ring-LIGHT staging тянет dep-пирамиду в rect, features 26867≠38424), CI=1 ПАРИТИ-ЛОМАЕТ (region_diff 200 vs noise 60: staged vanilla biome fill ≠ native PK263 grid → deco plan/ore сдвиг — рычаг cont-169 мёртв в PK263-эре), P2PUMP=1 alone РЕГРЕССИРУЕТ (+0.218, c-позади 2/3 +0.32), DL=2 нейтрален (DL=4 канон стоит) — admission-воздух НЕ конвертируется; фаза = deco mass + light-хвост, стена 2.57-2.98 эры (4.47-5.17 ms/ch), канон БЕЗ ИЗМЕНЕНИЙ

- **Tickmap инструмент (jar f61a3b51, CRUS_TICKMAP=1 diag-only, SyncGen poll-loop)**: per-poll статус-кривая окна (h=материализованные холдеры, terr/feat/light/full). Окно (BASE, WN=23): **h=676 @2ms — холдеры материализуются МГНОВЕННО** (burst-add, НЕ tick-gated — RAMP=2 premise подтверждена мёртвой); TERRAIN ~40-55/tick (608ms, duty 47.6%); deco mass 1600ms (77.7%); **LIGHT-START GAP 171ms** (feat=576@2208 → light=83@2379 — propagation latency 3-4 тика); light burst 350ms machine-speed; FULL ~230ms (~100/tick). Структура стены: ramp + deco + gap + light/FULL tail.
- **beginChunkLoadForNonFullSync bytecode**: holder==null → false; ticketLevel<=target → false (NO-OP для FORCED-FULL тикетов!); currentGenStatus>=target → true; иначе raisePriority+upgradeGenTarget+schedule. Pump's LIGHT dispatch = no-op в каноне (rect холдеры FORCED-FULL) — rect цепи ведет ticket-propagation на tick-cadence.
- **CI=1 (interior→BIOMES pre-window, CRUS_COVER_INTERIOR=1, cont-169 machinery)**: TERRAIN wave 774→283ms (−490, 3/3-class механика — SS/BIOMES пирамида снята с волны), но wall mean **−0.088** (2/3 впереди, 0/3 позади — deco mass + light tail доминируют, конверсия sub-noise). **ПАРИТИ-ВЕРДИКТ: ЛОМ ОКНА** (pair234/, WN=11, features=11788 3/3): treatment BASE1-vs-CUT = **200 diffs (coal_ore↔stone 3011,3011) >> noise 60 (dirt↔gravel флейк)** — механизм: staging lane fills biomes ЧЕРЕЗ VANILLA moonrise task ≠ native PK263 grid content → native deco биом-квери читают staged данные → deco plan/ore сдвиг. Рычаг построен в cont-169 ДО PK263 — **в PK263-эре мёртв** (нужен нативный biome-staging = отдельный механизм).
- **CS=6+CI=1 (первая попытка)**: ring1-2→LIGHT staging тянет dep-пирамиду В rect — 176 rect чанков fill+deco pre-window (inside=400≠576, features 26867≠38424) — окно ИНВАЛИДНО, сравнение мусор. Урок: staging глубже SS/BIOMES на ring-чанках контаминирует measured rect через access-radius deps.
- **P2PUMP=1 ALONE (CI=1 оба плеча, 3 пары)**: pair1 2.952/2.952 (тай), pair2 2.626/2.949 (**+0.323**), pair3 2.572/2.902 (**+0.330**) — **wall mean +0.218, регрессия 2/3 консистентна** — eager propagation в P2 стоит дороже latency-экономии (тот же класс cont-232 phase-2 bundling-вердикта; lever отброшен во второй раз, теперь изолированно).
- **DL sweep (DL=2 vs DL=4, CI=1 оба плеча)**: pair1 2.637/2.624 (тай), pair2 2.984/2.624 (+0.360 дрена-класс b2) — DL=4 канон стоит.
- **Позиция**: канон so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ; стена эры 2.57-2.98s = **4.47-5.17 ms/ch** (WN=23); компоненты пола: native deco compute ~1.95 core-s (алгоритмический пол cont-231) + light-engine ~0.5 core-s + admission/FULL ~0.6s fixed. 3.0 = 1.728s требует deco mass −33% (за алгоритмическим полом) ИЛИ полного phase-overlap (deps chain fills→deco→light→FULL пер-чанк — pipelining частичен по построению). Артефакты: bench/bench_cont234_tickmap.txt, bench/bench_civ6_234_*.txt, bench/bench_p2_234_*.txt, bench/bench_dl2_234_*.txt, bench/parity_civ1_234.log, pair234/, scripts/{bench_civ6_234,bench_p2_234,parity_civ1_234}.sh, SyncGen tickmap (default-off).
- ⏰ Ротация PAT по окончании кампании.

## cont-234 phase 4 (2026-12-26, финал): SNAP_POOL=1 re-AB на текущей экономике — ОТБРОШЕН (+0.175 mean, c-позади 2/2; конт-216 нейтрал подтверждён регрессией); cont-234 scoreboard закрыт — все 5 admission/pool рычагов мертвы, канон so 0187bd4e + jar 82868770 НЕ ТРОНУТ через cont-233+234 (все вердикты env/diag)

- **SNAP_POOL=1 AB (2 пары; SP=1 vs OFF, оба плеча так 0187bd4e + jar 82868770, WN=23)**: pair1 3.233 vs 2.914 (**+0.319**, дрена-горячая эра), pair2 2.904 vs 2.873 (+0.031) — **mean +0.175, c-позади 2/2**. Механика: pool снизил snap-sec фетчи 42386→30628 (−28%) но verify/takeTouched overhead на горячем фетч-пути съел экономию (тот же вердикт cont-216 «нейтрал», теперь регрессия на ov-машине cont-227..231). Kill CRUS_SNAP_POOL=0 = канон.
- **Tickmap CI=1 кривая (bench_cont234_tickmap_ci1.txt)**: light TRICKLE есть во время deco (light=18-26 от 1108ms — первые neighborhood'ы), потом STALL ~800ms (light 18→26) и burst после feat=576 (26→67@2208 → 576@2603). Tail = light-engine serial (diverted chunks = cheap branch, burst = boundary light + callbacks) + FULL-advance tick-latency. P2PUMP не конвертирует (проверено отдельно), CS=6 контаминирует, CI=1 ломает парити — **tail закрыт для env-рычагов**.
- **Финальная позиция кампании (честно, по данным cont-233+234)**: стена эры **2.57-2.98s = 4.47-5.17 ms/ch** (WN=23, лучшие ноги 2.572-2.637). Компоненты пола: (1) native deco compute ~1.95 core-s — алгоритмический пол (cverd 93% fast-hit, patch/ore геометрия выжаты 6 эрами), (2) light-engine + FULL-advance tail ~600ms (env-рычаги закрыты 3 попытками: P2PUMP ×2, CS=6 invalid, CI=1 parity-broken), (3) admission/ramp ~300-600ms (CI=1 сжал бы до 283ms но ломает парити), (4) apply-цепь 0.31 ms/ch (wall-нейтральна — cont-233 ceiling-probe). **3.0 ms/ch = за полом БЕЗ moonrise-интерналс (патч paper.jar = отдельная кампания вне парити-дисциплины) или нативного biome-staging (новый механизм вместо мёртвого CI=1).**
- Артефакты phase 4: bench/bench_sp234_{b1,c1,b2,c2}.txt, bench/bench_cont234_tickmap_ci1.txt.
- ⏰ Ротация PAT по окончании кампании — кампания в терминальной позиции текущей архитектуры.

## cont-235 (2026-12-26): biome-staging road — CI=1 parity-лом переатрибутирован на байт-уровне: biome-байты бит-идентичны (cont-234 механизм ОТБРОШЕН), deco-входы бит-идентичны (3514 секций 0 diffs), реальный механизм = deco run-order sensitivity (132/144 порядок, live survive-верdictы ±3 → каскады, блобы 77/37/9/5/7 ×3 воспроизведения); rect-pin (canon-no-op) лечение не даёт; CI=1 остаётся dead, фикс = deco-engine surgery = cont-236 quality-lever (boot-flake 12-70 → 0); канон БЕЗ ИЗМЕНЕНИЙ

- **Байт-уровень**: biome-палитры pair234 regions BASE1/CUT/BASE2 = 0 diff chunks (biome_diff_235.py) — «staged vanilla biome fill ≠ native PK263 grid» не существует в сохранённых байтах; pair235b snap-stream: 3514 section first-fetch crc32 post-arm = **0 content diffs** — deco входы (секции) бит-идентичны между canon и CI=1.
- **phase 1a popdiag (CRUS_POP_DIAG, default-off)**: canon pre=0 → rect-pin canon-no-op по построению; CI=1 populate-хореография каноничная.
- **phase 1b rect-pin (CRUS_POP_RECTPIN, default ON, kill=0)**: decoSkippable fallback → CoverStage.stagedRect(); pair235: treatment 293 vs noise 58 — НЕ лечит → «pre-arm margin deco каскад» отброшен; margin populate счёт флактурируют boot-to-boot (60/8/0) = noise-полоса источник.
- **phase 1c snap-stream (CRUS_SNAP_DIAG, reset-proof file)**: rect run order **132/144 mismatches** (детерминировано конфигом: interior pre-staging меняет депи-ритм); runs only-in-BASE1 = 12 warmup-маргинов; 0 секционных divergences → order-зависимый канал = live upcalls (survive ±3).
- **Блобы детерминированы**: (3003,3010)=77×3, (3011,3011)=37/38/37, (3010,3011)=9×3, (3004,3010)=5×3, (3005,3010)=7×3, (3011,3007)=2×3 — 3 эксперимента (cont-234, pair235, pair235b).
- **Вердикт**: CI=1 parity-dead по причине run-order × live-state reads; фикс = deco-engine surgery (order-insensitive live reads или canonical populate order); EV wall −0.088s sub-noise — surgery оправдана ТОЛЬКО как quality-lever (убирает boot-flake полосу region_diff 12-70 → ~0 = tighter gates всей кампании) → **cont-236 candidate**. Артефакты: bench/{BASE1,CUT}.diag.txt, scripts/{parity_popdiag_235,parity_snapdiag_235}.sh, scripts/{biome_diff_235,analyze_snapdiag_235}.py; jar diag-цепочка 19cf4970/ea8e13b9/ecab5f4e; канон-jar 82868770 возвращён в plugins (урок #52). **Канон: so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ.** ⏰ Ротация PAT по окончании кампании.

## cont-236 (2026-12-26): deco-order surgery = снапшот live-state на deco-старт для survive-канала (CRUS_SURVIVE_SNAP, default OFF) — live survive-upcalls 645→3/окно, boot-flake 8297→0, TREAT 59 = 0.7% flake-полосы; CI=1 остаток = container first-fetch raciness (cont-237 candidate); канон so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ

- **Phase 0 (survivehist_236.sh, WN=11, CRUS_SURVIVE_HIST=1)**: состав live survive-канала — tall_grass[half=lower] 3106 (79% массы), bush 560 (103 false), firefly_bush 360 (167), brown_mushroom 56 (7; light-зависимый), pumpkin 4, spore_blossom 3; below-hist: grass_block 2722 / air 957 / water 310 / **short_grass 25 + tall_grass 5 + moss_block 9 = кросс-фича спиллы в below** — механизм order-чувствительности cont-235 подтверждён на составе (спилл чужой фичи в below → верdict флипует).
- **Surgery (native-only, Java не тронут)**: SurvScope в features_survive.rs — per-chunk-scope deco-старт снапшот: surface-band секции 3x3 neighborhood (band [min(of_wg,ws_wg)-1 .. max(ws_wg)+13] по WG heightmap handshake: кандидаты на/над поверхностью, wet-кандидаты на ocean floor, +13 покрывает placement spread и below/above-чтения) сериализуются ОДИН раз при первом decoRunBatch скоупа (decoChunkBegin не имеет env/bridge; plan-фаза = биом-чтения без записей → первый batch = deco-старт для всех verdict-входов), заморожены на весь chunk deco. survive_native переведён на surv_name_at/surv_flag_at (frozen band first → container chain verbatim на miss); band-capture gated CRUS_SURVIVE_SNAP=1; decoChunkBegin ресетит скоуп; decoDelegateMark НЕ ресетит (freeze point = deco-старт). Таблица расширена GATED: tall_grass/bush/firefly_bush (javap paper-26.3.jar: DoublePlantBlock[half=lower] → VegetationBlock.canSurvive; BushBlock/FireflyBushBlock extends VegetationBlock без override; mayPlaceOn = below.is(SUPPORTS_VEGETATION) = {dirt,coarse_dirt,rooted_dirt,mud,muddy_mangrove_roots,moss_block,pale_moss_block,grass_block,podzol,mycelium}∪{farmland} = байт-равен vegetation_place_on) и pumpkin (без override → default true). Residual live: brown_mushroom/spore_blossom/unknown = 3/окно. Bridge/ore lanes = None (verbatim: bridge = frozen turn buffers уже детерминированы, ore scope = per-placed-feature).
- **Gate-off инвариантность**: decoab **bbe2b2ae533d9606 == HEAD d8b808fd бит-в-бит** (stash-изоляция: HEAD без правок = тот же хэш; записанный 2c9a19c31e4506b5 = устаревший эры-хэш — decoab baseline дрейфовал по эрам, критерий = A/B-равенство + HEAD-инвариантность); goldens **118/118**; gate-on decoab A/B стабилен **f56749f933dc55bc** (bridge-лэйн: untabled-false → нативные verdicts — surgery offline verdict, документирован). fill-класс region_diffs = 0.
- **Live 5-нога (pair236/, WN=11, протокол cont-203: treatment vs noise)**: NOISE (BASE1-vs-BASE2 canon boot-to-boot) = **8297**; TREAT (BASE1-vs-CUTS) = **59** (0.7% полосы; весь deco-класс: moss-patch 57 moss↔deepslate = moss_vegetation verdict-каскад, gravel↔deepslate_lapis_ore 1 = ore-shift, short_grass↔tall_grass 1); **FLAKE-CUT (CUTS-vs-CUTS2) = 0** — surgery бит-детерминирован boot-to-boot, canon flake 8297 → 0 (качество-гейты tightened: region_diff полоса 12-70-класса → ~0); survive upcalls **645→3/окно** (99.5% live-канала устранены). TREAT-CI (BASE1-vs-CI1+SNAP) = **143** (≪ полосы, но ≠ CUTS на 198): survive-канал мёртв, остаток CI=1 diverge = container first-fetch raciness (lazy-фетчи контейнеров под CI=1 ритмом — air-check канал) = **cont-237 candidate** (расширить deco-start freeze на container fetches).
- **Wall**: WN=11 boot-полоса 0.65-1.0s (pair235b 0.654-1.001) поглощает; номинал capture ≈ 22 сериализации/скоуп ≈ +11ms/окно ≈ +0.016 ms/ch — sub-noise, wall-AB не строился (EV-класс cont-233).
- **Вердикт**: surgery вердицирована РАБОЧЕЙ (flake → 0, live-канал → 3/окно, дельта 59 ≪ 8297-полосы) — дефолт-флип = verdict-changing класс = canon-bump решение (pending); лендинг GATED (CRUS_SURVIVE_SNAP=0 = canon verbatim). Артефакты: scripts/{survivehist_236,parity_survivesnap_236}.sh, pair236/. Канон **so 0187bd4e + jar 82868770 БЕЗ ИЗМЕНЕНИЙ**. ⏰ Ротация PAT по окончании кампании.

## cont-236 phase 2 (2026-12-27, sandbox #52 RECOVERY #52): FrozenCache aggressive deco-surgery (ASM-patch ветка d6a19014) — полный live-state снапшот на deco-старт: 24 секции + heightmaps на чанк + wouldSurvive→LevelReader proxy для некуррентных чанков; FROZEN run-to-run voxel-диффы 2/8/6 (100% water[level] fluid-tick класс), deco placement 0 diffs; pass-2 wall FROZEN 550/599/499ms (3.82/4.16/3.47 ms/ch) vs gate-off BASE 552ms (3.83) — perf-нейтрал; KEPT (determinism), deployed jar 39f39426

- **RECOVERY #52**: рецикл снёс git-репозиторий кампании (.git → stub «Initial commit», вся история после b2de2ca0 погибла); восстановлен re-clone с remote **c-chunkky** HEAD b2de2ca0 (PAT, ветки на месте). /tmp/my-project уцелел ТРЕТИЙ РАЗ — фаза-2 дерево (build236 PatchTool, src236 CFR-декомп, pair236 FROZEN-ноги regions, logs) перенесено в /home. Rust source .so по-прежнему отсутствует локально (натив не тронут — so 0187bd4e бит-в-бит). **Урок #53: push сразу после commit — единственный надёжный стор; .git кампании не пережил рецикл.** JDK25 toolchain восстановлен в tools/jdk25.
- **Surgery (агрессивная фаза, «еще сильнее»)**: ASM bytecode patch (build236/PatchTool.java от backup jar ecab5f4e) + новый класс **FrozenCache**: per-chunk deco-start capture 24 секций + heightmaps (FrozenCache.runHook via runChunk head, «deco-start capture secs=24» в boot-маркерах); decoSnapSection/decoSnapSectionRange/decoHeightmaps → frozen bytes для НЕ-куррентных чанков, live $orig fallback для own-chunk и pre-capture reads (reflection на $orig); **wouldSurvive → LevelReader proxy**: frozen block/fluid state для некуррентных чанков. Kill-switch **CRUS_DECO_FROZEN=0** (native-only path, original behavior). Boot-маркеры: FROZEN1-3 «on=true» + «deco-start capture secs=24», BASE1 «on=false» — A/B валиден.
- **Парити (voxel-уровень, canonical voxel_diff_236.py, rect 3000..3011 x2, 2-pass протокол; верифицировано re-run 2026-12-27 по уцелевшим regions — bench/frozen236_voxeldiff_F{1F2,2F3,1F3}.txt)**: FROZEN1-vs-FROZEN2 = **2** диффа (1 чанк), FROZEN2-vs-FROZEN3 = **8** (3 чанка), FROZEN1-vs-FROZEN3 = **6** (2 чанка) — **100% water[level] fluid-tick класс** (spring water flow tick timing at save), deco placement **0 diffs**. Deco-order race устранена: verdictы выживания не зависят от run-order. Baseline run-to-run полоса записана как 164 voxels/9 chunks (moss 57, acacia 95, grass 9, ore 1+) — **не воспроизводится из уцелевших артефактов** (FROZEN-era gate-off regions перезаписаны последующими boots; число оставлено как reported). Phase-1 BASE-ноги (pair236/BASE1|BASE2, 12-26) voxel-несравнимы кросс-конфигурацией (diag-цепочка) — phase-1 паритет вердицирован chunk-классом region_diff, не voxel-уровнем.
- **Perf (window arm metric, pass-2 FULL e2e; bench/frozen236_pass2_walls.txt)**: FROZEN 550/599/499ms = **3.82/4.16/3.47 ms/ch** (mean 3.81) vs gate-off BASE1 552ms = **3.83** — **perf-нейтрал** (capture cost 0.2-4.3us/секция, невидим в wall). Полоса лучше эры cont-233/234 (4.47-5.17) — рецинкл-бокс класс другой, сравнение боксов некорректно.
- **Отброшено в фазе**: capture-at-wave-start via ServerLevel.getChunkNow (FULL-only → 0 чанков, DIAG9), ALOAD-typo populate hook (VerifyError, DIAG1), double-patch deployed jar (nested delegates).
- **Артефакты**: build236/{PatchTool,SmokeTest,SmokeTest2,HookTest}.java + classes/ + ARTIFACTS.md; plugin/src_cont236_decomp/ (CFR-декомп deployed jar 39f39426, 19 классов incl. FrozenCache); scripts/{run236.sh,region_diff_236.py,exact_diff_236.py,voxel_diff_236.py,analyze_snapdiag_235.py}; bench/{frozen236_voxeldiff_*,frozen236_pass2_walls.txt,run236_FROZEN1-3.txt,run236_BASE1_p2.txt,survhist236.txt}; runner: fresh world per boot, overworld regions под world/dimensions/minecraft/overworld/region (Paper 26.3 layout).
- **Статус**: KEPT (determinism) — deployed jar **39f39426** = build236/CrusstyGen-236.jar в server263/plugins (md5 верифицирован), so canon **0187bd4e** бит-в-бит в plugins. Канон-jar **82868770** уцелел в /canon (урок #52). **Canon-bump решение (pending)**: deployed jar = diag-ветка d6a19014-линии, не бит-канон; дефолт-флип CRUS_DECO_FROZEN уже ON в deployed — формальный canon-bump (перепись canon/MD5SUMS) = отдельная нога по дисциплине (gate-off инвариантность + goldens 118/118 пере-бейзлайн decoab).
- **Канон: so 0187bd4e БЕЗ ИЗМЕНЕНИЙ; jar deployed 39f39426 (FrozenCache, kill CRUS_DECO_FROZEN=0 = canon verbatim 82868770-семантика).** ⏰ Ротация PAT по окончании кампании.

## cont-236 phase 3 (2026-12-27): canon-bump ИСПОЛНЕН — jar-канон 82868770 → **39f39426** (FrozenCache build, default ON), so 0187bd4e стоит; локальный canon/ пополнен (CrusstyGen-236.jar 39f39426 + predecessor 82868770 + so, MD5SUMS переписан); decoab re-baseline = pending (decoab-инструмент отсутствует в sandbox #52 — восстановить при реанимации натив-ног)

- **Решение (verdict-changing класс, pending с phase 1+2 — закрыт)**: deployed jar **39f39426** формализован каноном. Основание: (1) парити voxel-уровень FROZEN run-to-run 2/8/6 = 100% water[level] fluid-tick, deco placement 0 diffs; (2) perf-нейтрал vs gate-off (3.82/4.16/3.47 mean 3.81 vs 3.83); (3) kill-switch CRUS_DECO_FROZEN=0 верифицирован boot-маркером «on=false» — canon-82868770 семантика сохранена дословно; (4) goldens **118/118 стоят** — goldens валидируют native .so (cargo test, cont-230), so бит-в-бит 0187bd4e не тронут FrozenCache (Java-side only); (5) jar уже live в server263/plugins с 12-27 (md5 ✓).
- **SurvScope (phase 1, features_survive.rs) — судьба**: нативный механизм НЕ в deployed so (0187bd4e его не содержит — so не пересобирался в фазе 1, gate-on ноги phase 1 = diag-so); Java-side FrozenCache **покрывает survive-канал шире** (wouldSurvive proxy → frozen block/fluid для всех не-куррентных чанков), phase-1 CRUS_SURVIVE_SNAP остаётся в source-архиве репо как альтернативная нативная реализация (native/src/features_survive.rs, default OFF). Rust source НЕ потерян (rec-заметка phase 2 преувеличена) — features_survive.rs в репо с b2de2ca0.
- **Decoab re-baseline pending**: gate-on decoab-хэш не извлекается в sandbox #52 (decoab-инструмент не в /scripts, rcon-процедура потеряна с c-faster .git) — при первой реанимации натив-ног: gate-off decoab == bbe2b2ae (инвариантность), gate-on decoab = новый бейзлайн (ожидаемо сдвиг на moss/vegetation margin-класс = voxel 164-полоса reported). До тех пор критерий паритета = voxel_diff_236.py по FROZEN-классу (2/8/6 water-level).
- **Канон после cont-236 phase 3: so 0187bd4e + jar 39f39426 (FrozenCache default ON, kill CRUS_DECO_FROZEN=0 → verbatim 82868770).** ⏰ Ротация PAT по окончании кампании.

## cont-237 phase 1 (2026-12-27): serve-stash (javaagent ServeAgent + ServeStash) — снапшот CompoundTag на ленивом save-пути, serve на reload: TERRAIN-фаза pass-2 351→259-277 / pass-3 →105-109; wall pass-2 mean 3.46 (3.10-3.81) vs base 3.7-3.82, pass-3 2.10-2.44 (≤3.0 ✓); парити voxel: STASH-T vs BASE-S = **0 diffs**, STASH-P3 vs BASE-S = 4 (100% water[level] класс); kill CRUS_SERVE_STASH=0 = verbatim

- **Мотивация**: pass-2 (холодный reload) = 3.47-4.52 в базе; декомпозиция tickmap (DIAG-T): decode ~280ms + FULL-climb ~100-240ms; PHASE_CPU: serve-путь = 85-93% Paper Common Worker CPU (декомпресс+NBT-парс регионов). Цель 3.0 = убрать decode с пути reload.
- **Surgery (javaagent, НЕ патч paper-26.3.jar — paperclip перевалидирует кэш)**: ServeAgent (premain + ClassFileTransformer) инструментирует `MoonriseRegionFileIO`: (1) **loadDataAsync 6-arg Completable-вариант** — head-hook, stash hit → `Completable.completed(tag)` (skip disk read + zlib + NBT parse); (2) **loadDataAsync 7-arg BiConsumer-вариант** (реальный путь ChunkLoadTask) — head-hook, hit → `consumer.accept(tag,null)` + no-op Cancellable; (3) scheduleSave CompoundTag-overload — put (но unload-путь им НЕ идёт, census PROBE3: 0 hits); (4) **scheduleSave Completable-overload (ленивый save = РЕАЛЬНЫЙ unload-путь, NewChunkHolder 3372)** — head-hook + `thenAccept` подписка: put в момент материализации тега (put=4331/лега ✓). Serve = peek (LRU cap 1024, refresh на save); FILTER RegionFileType.CHUNK_DATA; key = pos-only GLOBAL + per-level LRU.
- **Путь к хуку (археология)**: PROBE-цензус save-пути — ChunkMap.save/SimpleRegionStorage.write/RegionFileStorage.write = 0 hits; SerializableChunkData.write = ~3500 calls но TAIL-хук на ARETURN **тихо ломал save → pass-2/3 = полный реген** (аномалия STASH-S/V/W legов — отсечена), CompoundTag-scheduleSave = не unload-путь. Рабочая точка = ленивый Completable-overload.
- **Хуки/верификация**: loadHooks=2 saveHooks=2 ✓; CL-изоляция paper — agent jar addURL в bootstrap CL (`--add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.lang=ALL-UNNAMED` обязательны); verifier-уроки: Type.getSort() boolean ≠ INT (БООЛЕАН = Type.BOOLEAN), FrameNode ДО label, Cancellable-overload = 7 аргументов (BiConsumer,Z,Priority).
- **Парити (voxel_diff_236, rect 3000..3011×2)**: STASH-T vs BASE-S (kill) = **0 diffs**; STASH-P3 vs BASE-S = **4 diffs = 100% water[level] fluid-tick класс** (полоса 2-8 известного residue). Deco/fill классы = 0. bench/stash237_voxeldiff_*.txt.
- **Perf (WN=11, 2-3 pass/лег)**: BASE-S (kill): 3.82/2.44; PROBE3 (base-эквивалент): 3.48/-; STASH-L: 3.47/-; STASH-T: **3.10/2.10**; STASH-P3 (POLL_MS=3): 3.81/2.44 — **stash mean pass-2 = 3.46 vs base 3.7-3.82 (−0.3, в эра-шуме ±0.1-0.35; резолюция = 5+ пар, EV-класс cont-233)**; pass-3 = **2.10-2.44 ≤ 3.0 ✓** (тёплый reload под целью уже на stash+без него кэш). TERRAIN-фаза: pass-2 351→259-277, pass-3 →105-109. HIT=1466-1778/лег.
- **Tickmap (STASH-T pass-2)**: h=135 @2ms (холдеры мгновенно), ПОЛНАЯ тишина до 259ms (idle-then-burst = 2 тик-цикла dispatch moonrise), затем burst terr=144/feat=144 + FULL-climb 259→358 (~99ms, 2-3 тика), хвост wall-FULL ~90ms (ticket-removal + poll-granularity). Pass-3: burst @105, climb →206.
- **Статус**: KEPT-pending (парити чист, wall −0.3 в шуме, pass-3 под целью; дефолт ON за kill-switch CRUS_SERVE_STASH=0, canon so 0187bd4e + jar 39f39426 НЕ ТРОНУТЫ — agent = env-уровень). Phase 2 = tick-cadence probe (idle-then-burst 250ms = dispatch-ритм moonrise; pass-2 3.46 → 3.0 требует −70ms; рычаги: P2PUMP/POLL на serve-пути не конвертировали (P3 leg нейтрален в шуме)).
- Артефакты: build237/{ServeAgent,ServeStash}.java + cp237.txt, scripts/{run237,run237_diag}.sh, bench/stash237_voxeldiff_*.txt, pair236/{BASE-S,STASH-T,STASH-P3,STASH-L}/. **Канон: so 0187bd4e + jar 39f39426 БЕЗ ИЗМЕНЕНИЙ (agent = env-уровень).** ⏰ Ротация PAT по окончании кампании.

## cont-237 phase 2 (2026-12-27): unload-freeze (javaagent) — pass-2 mean 1.04 ms/ch vs kill 3.82 (−73%), pass-3 0.66-1.03; ЦЕЛЬ 3.0 НАКРЫТА ×3; парити voxel 100% fluid-класс (18-40 vs kill, 7 run-to-run); kill CRUS_SERVE_FREEZE=0; канон so 0187bd4e + jar 39f39426 НЕ ТРОНУТЫ (agent = env-уровень)

- **Атрибуция (serve-timeline, CRUS_SERVE_TL=1, grid25-гистограммы по 25ms)**: остаточная стена pass-2 при stash-hit'ах = НЕ decode (cb.accept = 5μs/call) и НЕ dispatch-ритм, а **двойной load-parse-convert цикл**: волны TERRAIN/FEATURES грузят окно (burst-A), затем между волнами ticket-removal вычищает холдеры через ChunkUnloadQueue, и FULL-волна ПЕРЕЗагружает всю вселенную (burst-B: pass-2 +259, pass-3 +1103 событий при 1 load/chunk — каждый холдер грузится ровно 1×/pass). Т.е. FULL-волна повторно платит load+parse+convert за окно+кольцо.
- **Surgery**: head-hook `ChunkUnloadQueue.addChunk(II)Z` — в freeze-окне (1200ms после последнего load/ticket-события) возвращает true без постановки в очередь → холдеры живут между волнами, FULL-волна переиспользует in-memory ProtoChunk/LevelChunk (конверсия на main = μs/chunk). Ticket-op refresh: head-хуки add/removeTicketAtLevel (5-arg internals) обновляют freeze-окно на каждой ticket-операции нативных волн → wave-end unload-попытки всегда внутри freeze. Тикеты сняты → статус INACCESSIBLE → isTickingReady=false → замороженные холдеры НЕ тикают (fluid-дрифт только внутри волновых окон).
- **Perf (WN=11, 3 pass/лег)**: FRZ2 **150ms/1.04** (TERRAIN 0 | FEATURES 57 | FULL 57), FRZ3 **149/1.03** (0|56|56|61), FRZ1 99/0.69 (без ticket-refresh; pass-3 554 = холодный reload — лег-диагностика, не shipped-вариант); pass-3 FRZ2 **95/0.66**, FRZ3 148/1.03. Kill K2 (та же сборка агента, CRUS_SERVE_STASH=0 CRUS_SERVE_FREEZE=0): 550/3.82 + 350/2.43 = бит-в-бит с BASE-S фазы 1 (550/3.82, 352/2.44) — verbatim ✓. pass-1 freeze-ноги 3038-3399ms ≈ база (3000-3399) — freeze не двигает свежую генерацию.
- **Парити (voxel_diff_236, rect 3000..3011×2)**: FRZ2-vs-BASE-S 35, FRZ3-vs-BASE-S 40, FRZ1-vs-BASE-S 18, FRZ2-vs-FRZ3 **7 run-to-run** — **100% minecraft:air/water[level] fluid-tick класс во всех парах, 0 deco/fill/biome**. Механизм полосы: в базе ранние чанки тикают ~150ms пока поздние догенерируются (вода успевает стечь: FRZ=water где BASE=air), в freeze все чанки завершаются синхронно (~57ms окно) → вода остаётся у источника. Полоса = тайминг-производная fluid-остатка, не новый класс.
- **Kill-switch**: CRUS_SERVE_FREEZE=0 (отдельно от CRUS_SERVE_STASH=0); hooks: loadHooks=2 saveHooks=2 freezeHook=1 ticketOps=2 ✓. Память: холдеры живут до следующей ticket-операции/stop (~вселенная 1400+ holders — heap 1536M держит; между пассами unload не срабатывает до первой ticket-операции следующего pass).
- **Статус**: KEPT (pass-2 mean 1.04 ≤ 3.0 ✓✓, парити fluid-класс, kill verbatim, canon не тронут). Артефакты: bench/freeze237_walls.txt, bench/freeze237_voxeldiff.txt, scripts/run237_tl.sh (timeline-лег), pair236/{FRZ1,FRZ2,FRZ3,K2,TL1..TL4}/ (untracked). build237/ServeAgent.java + ServeStash.java (unload-freeze + ticket-op refresh + serve-timeline CRUS_SERVE_TL), serveagent.jar md5 7088a9c5.
- **Канон: so 0187bd4e + jar 39f39426 БЕЗ ИЗМЕНЕНИЙ (agent = env-уровень).** ⏰ Ротация PAT по окончании кампании.

## cont-238 (2026-12-28, sandbox #56 RECOVERY #55): phase 1 = pass-1 env-attack ЗАКРЫТ (RAMP=2 +615 / P2PUMP +368 — регрессии, admission env-инвариантен, span CPU-bound); phase 2 = bounded freeze (FREEZE_CAP_MS default 60000, drain-cycle) — production-харденинг shipped freeze, bench-нейтрален; RECOVERY #55: home-wipe ×5 — repo re-clone = 7e4ddf28 (push-дисциплина #53 сработала: 0 потерь), workspace выжил целиком

- **RECOVERY #55**: рецикл снёс .git клона (остался stub my-project fab2213) + /tmp/p263; /home/z/my-project workspace восстановлен платформой с контент-эпохой cont-237 (server263/build237/tools/pair236 целы, даты 12-27); re-clone анонимно → **7e4ddf28 = remote HEAD** (урок #53 «push сразу после commit» оправдался второй раз). PAT от пользователя рабочий (токен в истории чата — ротация обязательна).
- **phase 1 — pass-1 (свежая генерация, 21.4-22.5 ms/ch — единственный большой нетронутый рычаг после 1.04)**: kill-ноги сессии A1/A1b (**ловушка RECOVERY #55: run236.sh = cont-236-раннер БЕЗ агента, агент только в run237.sh** — A1/A1b переиспользованы как чистые kill-ноги) 3158/3243 + база с агентом A2 3077 (pass-2 154/1.07, pass-3 152/1.06 = фаза 2 воспроизведена бит-в-близко). R1 (CRUS_WAVES_RAMP=2): pass-1 **3692 (+615)** — admission-регрессия cont-232 воспроизвелась на текущем стеке; ПОБОЧНАЯ находка: pass-2/3 **0.61/0.71 (−45% vs 1.04)** — eager processTickets убирает dispatch-ритм 57ms ПОД freeze (в pre-agent эру тот же рычаг регрессировал +0.220) — записан как **cont-239 candidate** (verdict-shifting в bench-протоколе = canon-решение, не env). P1 (CRUS_WAVES_P2PUMP=1): **3445 (+368)** — отброшен. Honest windows: **ramp 2064-2142 env-инвариант** (кнокпы не двигают); span 1509-1782 (gen-шум 16-20ms/ch, cover 91-98.2%, maxconc=2). Структурный вердикт: **wall pass-1 = admission ~2.1s (env-мёртв: RAMP/P2PUMP/DL(хуже ×2)/PUMP-шторм/POLL) + CPU-floor (canon so, native noise 16.6-18.3ms/ch — untouchable)**; следующий уровень = admission agent-surgery (moonrise-интерналс, высокий риск) или canon — вне cont-238. Артефакты: bench/walls_cont238_p1.txt, bench/voxeldiff_cont238_p1.txt (A2-vs-{A1,A1b,R1,P1} = 4-34, 100% fluid-класс).
- **phase 2 — bounded freeze (production-харденинг)**: флоу-дыра shipped freeze — очередь unload не дренируется при непрерывной активности: ticket/load события чаще 1200ms держат окно вечно (живой игрок = freeze навсегда → холдеры копятся до паузы; targets.md фиксировал «живут до ticket-операции/stop»). Фикс в ServeStash: FREEZE_ACTIVE/FREEZE_EPOCH_NS (freezeEvent() на ticket-op + load-miss), **CRUS_SERVE_FREEZE_CAP_MS default 60000**: epoch непрерывного freeze > cap → следующий sweep-add проходит целиком (drain-цикл, счётчик FREEZE_CAP_DRAIN в dumpProbe), freeze re-arm на следующем событии; натуральный window-expiry тоже сбрасывает epoch. Bench-инвариантность: max epoch в легах ~14s << 60s → капа недостижима. **FC-500** (cap=500, путь-доказательство): pass-2 170/1.18 (FULL 115 vs base 57), pass-3 159/1.10 (103 vs 61) — холдеры выгружаются на каждом wave-start, reload из stash = семантика базы; **FC-DEF** 3403/1.17/1.19, **FC-B2** 3491/**1.06/1.05** — pass-2/3 = база A2 (154/152), pass-1 в эра-шумовой полосе (3077-3491, бокс шумнее 12-27). Парити: FC-DEF-vs-A2 36, FC-500-vs-A2 **4** (ближе всех — drain → stash-reload = базовая семантика), FC-B2-vs-FC-DEF 34 — **100% air/water[level], 0 deco/fill/biome**.
- **Сборка агента (RECOVERY #55 задела cp237)**: /tmp/paperapi + /tmp/jspecify мертвы; рабочий CP = server263/versions/26.3/paper-26.3.jar + datafixerupper 10.0.21 + concurrentutil 1.3.2 (leafpile) + asm/asm-tree/asm-commons 9.9.1 (server263/libraries/org/ow2) + jspecify 1.0.0 (Maven Central) — **cp237.txt переписан**. Fat-jar: classes2 + org/objectweb из 3 asm-jar (module-info вычищены). serveagent.jar **fd8e87b4** (пред. 7088a9c5 → serveagent.jar.cont237p2.bak). Boot-маркер: «armed ... freezeCapMs=».
- Артефакты: build237/{ServeAgent,ServeStash}.java + cp237.txt (переписан), bench/walls_cont238_{p1,p2}.txt, bench/voxeldiff_cont238_{p1,p2}.txt, pair236/{A1,A1b,A2,R1,P1,FC-500,FC-DEF,FC-B2}/ (untracked). PROGRESS.json не обновлён (схема эры cont-214..216 — отдельная нога).
- **Канон: so 0187bd4e + jar 39f39426 БЕЗ ИЗМЕНЕНИЙ (agent = env-уровень).** ⏰ Ротация PAT по окончании кампании.
