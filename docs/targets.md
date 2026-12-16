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
| A5 | Архитектура: biomes::search кластер (B2: ~15% нативного CPU — distance 4.7 + search 2.4 + dist_sum 1.4 + closure 2.7 + wrapping_* 4.1). **cont-203-b2 находки**: (1) существующее мемо (cont-202, CRUS_BIOSEARCH_MEMO, 8192 direct-mapped) NET-ОТРИЦАТЕЛЬНО на 26.3 quart-волке: офлайн A/B biome263bench ON 1.599ms/ch vs OFF 1.556ms/ch (+2.8%); (2) обход интерливит 16 колонок (sy,x,y,z) → мемо-слоты колонок вытесняют друг друга; (3) дизайн фикса: per-column под-мемо (16 × 256 слотов, полный ключ 7-tuple сохранён — бит-точность того же класса, что текущее мемо, гейт = goldens + fill-bytes) ИЛИ reorder по колонкам (запрещён — warm-start порядок = vanilla-семантика tie-break). fill_biomes263 уже оптимален по климатам (pass1 = 80 evals/chunk, depth = один volume fill) — оставшийся кластер = сам search. **cont-206 инструментальный leg (CRUS_BIOSEARCH_DIAG=1, biome263bench, 30720 вызовов / 20 чанков) ОПРОВЕРГ теорию вытеснения и убил ВСЮ семью мемо**: distinct/chunk = 1536.0 (КАЖДЫЙ кортеж уникален), consec=0, colrep=0, memo_hits=0 за весь прогон; colrep5=99% (соседние кварты колонки отличаются ТОЛЬКО depth), depthrow=75% строк с равным depth по 4 z-колонкам — но depth-боксы пресета ТОЧКИ ([d,d], 7591/7594) ⇒ partial-key кэш невозможен; zd=0 (ноль-дистанционный warm-shortcut — кортеж внутри бокса предыдущего результата — тоже 0: 5 полей соседних колонок не лежат в боксе предыдущего листа). Потолок hit-rate ЛЮБОГО full-key мемо = 0%. Реализация per-column под-мемо ОТБРОШЕНА до кода. Отрицательный эксперимент №2: branchless Param::distance (up.max(down).max(0), бит-точно на 45564 боксах — 0 вырожденных) — МЕДЛЕННЕЕ на ~2-3% (release ON 1.592-1.603 vs 1.553; LLVM и так собирал ветку в cmov, второй cmov на горячем пути дороже предсказуемой ветки) — откат. **Landed (cont-206)**: (1) CRUS_BIOSEARCH_MEMO default ON→OFF (0% попаданий измерено; opt-in =1 сохранён; relfast A/B: default 1.658 → 1.580 ms/ch = −4.7% стенда биома; release −2.2%); (2) quantize_f32 hoist на колонку в fill_biomes263 (96×5 повторов → 1×5, бит-точно, нейтрален на bench — free CSE). Оставшийся кластер = константа самого search (прунинг не стреляет: bbox верхних уровней широк в 5 полях и не режет depth-точки) → следующий рычаг = i64-SIMD dist_sum по детям (vpmullq, AVX-512DQ, SoA-раскладка space) + пере-упаковка Node::SubTree space; бит-точность того же класса (те же i64-операции, без пере-упорядочивания обхода) | −1…2 CPU-s/window (потолок: кластер 15% минус машина) | частично done (инструмент + флип дефолта landed; SIMD-search — следующий leg) | relfast default 1.658 → cut 1.580 ms/ch (−4.7%); release ON 1.553→OFF 1.528 (−2.2%); 117/117 goldens; decoab bbe2b2ae533d9606 | - |
| A6 | Архитектура: deco END-batch → нативные порты deleg-фич + ore candidate-loop cut. **Часть 1 (deleg-порты) done**: корень = TerraLith-оверрайды minecraft:* placed с dangling 26.3-рефами (patch_grass→missing; DFU-миграция только на сервере) + named-provider alias (cave_vines_body). Фиксы: (1) CRUS_PROV_RESOLVE mode-2 = дефолт (kill-switch =0); (2) dangling-override → vanilla-семантика (CRUS_DANGLING_VANILLA=0 kill-switch; crusdelegdump доказал vanilla-resolved конфиг count 2+32). Verdict: delegate=0 (было 154), DELEG-батч исчез (1804→0), upcalls −17k, lane CPU −0.45 CPU-s; **wall нейтрален** (9.53 vs 9.02/8.89 band ±1.3 — урок cont-197 «порт невиден в стене» подтверждён); парити-пара region_diff 144 чанков: treatment 475 < noise 608 (одна категория vein/clay band); 117/117 golden. Сырое: bench/probe_cut203_deleg.txt, /tmp/parity_pair.log | FEATURES-волна −0.8…1.5 ms/ch → фактически 0 (нейтрал, kept ради delegate=0) | done (частично) | END 4575.6ms/676 | END 6107/676 (+native patch_grass 241), DELEG 1804→0 |
| A6b | Архитектура: ore box-итерация → SIMD — ОТБРОШЕНА по цифрам: disc-range не режет итерации (vanilla box = уже аналитический экстент; itern 6.05B vs 6.08B — идентичны), candidate-путь = 80% ore (CAND_POST 6.69s vs box-iter ~1.5s), SIMd итераций = ≤0.3s потолок | ≤0.16 ms/ch wall | отброшено | boxw 7.64s (iter ~1.56), CANDW 6.08s | itern 6.053B vs 6.076B (off/on) |
| A7 | Архитектура: перекрытие TERRAIN/FEATURES волн (deco lanes стартуют на TERRAIN-готовых секциях без барьера FEATURES) | wall −0.5…1.5 ms/ch | todo | - | - |
| A8 | Архитектура: struct/deco JNI-порт (снижение границы Java↔Rust: batch-JNI, меньше up-calls). Сырое: upcalls=153473/window | - | todo | 153473 | - |

Отброшено (с цифрами):
- (пусто — записывается по мере экспериментов)

---

## Протокол замера
- Честное окно: `bash scripts/e2e_honest_window.sh` c env canon-протокола,
  сырой вывод целиком в `bench/bench_<tag>.txt` (wall, waves, honest-e2e,
  cpu-дельты, TPS/сущности/тик).
- Верификация изменения: ABAB (base vs cut), каждый leg — сырой вывод;
  золотые 117/117 (relfast) на каждой сборке; при парити-риске — judge CI.
- Профиль: `bash scripts/profile_session.sh <tag>` + `scripts/resolve_samples.py`.
