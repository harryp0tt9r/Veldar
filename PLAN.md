# PLAN: шаг 0.3.4 «Малое Горнило II»

Статус: единственный источник правды для агентов цикла.
Ветка интеграции: `feature/0.3.4-crucible-stage-2`.
База: `origin/feature/0.3.3-small-crucible`, коммит `db25c4f82a77f19befd4aa45c1037f61adecc796`.
Предусловие выполнено: HEAD 0.3.3 совпадает с origin, GitHub Actions `build` зелёный: https://github.com/harrypotterrust-del/Veldar/actions/runs/45923777103.

## 1. Общие правила и границы

Реализовать только задачу 0.3.4 и перенесённые из 0.3.6 источники резерва. Запрещены ступень 3, Сверка, неустойчивость, Вставшие, осколки в цене (`shards_enabled=false`), холод, Призыв, реальные вторые ACTIVE-эффекты, прочее содержимое 0.3.5+ и общий ребаланс сил. Вторая сила разблокируется существующим data-driven каркасом, но её эффект остаётся задачей собственной версии и не заявляется реализованным.

Не редактировать, не коммитить и не удалять пользовательские незакоммиченные документы: `AGENTS.md`, `docs/FINALE_CONCEPT.md`, `docs/LORE.md`, `docs/README.md`, `docs/BALANCE_AUDIT_BEF91EC.md`, `docs/GRIDLOCK_DIGEST.md`, `docs/GRIDLOCK_VIDEOS.md`, `docs/LORE_CLOSING_PROPOSAL.md`, `docs/LORE_LEDGER.md`, `docs/LORE_V2_BRIEF.md`, `docs/apodictic/`, `docs/archive/LORE_v1_2026-10-27.md`. Аудит разрешено только читать.

Не работать в `main`, не делать force-push. Каждый разработчик — medium reasoning, отдельный worktree и ветка. Ревьюер — high reasoning и свежий контекст. Всем агентам работать молча, без промежуточных комментариев. Каждый начинает с `git diff` по своей задаче, читает только разрешённые файлы, прямые зависимости и документы требований, запускает проверки задачи, не выходит за разрешённые файлы, делает мелкие коммиты `0.3.4: ...` без соавторства. Задачи, выполняемые параллельно, не пересекаются по файлам.

Обязательные требования движка: существующие centre slot, пьедесталы и persistent stocks 0.3.3; transient rite state/claims без сохранения незавершённого ритуала; предметы физически остаются на месте до commit; около 160 тиков; один атомарный commit с nonce; точное частичное потребление stacks; никаких Container/WorldlyContainer/Fabric Storage и автоматизации; claims освобождаются при любом исходе. Проверки запуска: владелец → резерв → осколки, если включены → эфир → пьедесталы; первая ошибка одной строкой до 55 знаков.

Успех в последнем тике: повторно проверить всё, изъять точные подношения, атомарно списать ровно P эфира без частичных списаний, `MasterService.promote`, +8 к резерву с пустой новой глубиной, Зарубка и заголовок «Узнала руку», сообщение второй силы, `Component.keybind` о будущем Призыве без его реализации, контракт 60 секунд без штрафов холода без реализации холода. Бесплатные отмены: PvP-удар, разрушение/нарушение структуры, подмена вещи/владельца, Shift+ПКМ во время лучей, unload/restart, нехватка эфира в последнем тике, повтор завершённого commit. Платный срыв: владелец дальше 5 блоков, урон моба/мира, смерть, выход; дары и вещь сохраняются, осколков нет, частичных списаний у нескольких плательщиков нет.

Помощники: до трёх допущенных присевших игроков в радиусе 4; ворота только у владельца; выбывший перекладывает долю на ведущего; платёжеспособность всех проверяется в последнем тике; распределение `floor(P/N)` и остаток `P mod N` по одному, сумма строго P (11 при четырёх = 3+3+3+2).

## 2. MIGRATE-0.3.4 — совместимость до игрового кода

Исполнитель: отдельный агент до всех разработчиков. Использовать принятые `docs/MIGRATION_0.3.2.md`, `docs/MIGRATION_0.3.3.md`, фактический diff 0.3.3 и документы задачи; неизменённые форматы повторно не анализировать.

Результат `docs/MIGRATION_0.3.4.md`: breaking changes; переход 0.3.3 → 0.3.4; хранение лагерей/якоря и идемпотентность; переиспользование centre slot, пьедесталов и stocks; transient rite без resume/escrow; атомарный promote и списания; сеть/клиент/сервер/VersionCheck; ритуальные JSON, теги, datapack и `/reload`; старые миры, backup и откат; обязательные проверки. Отдельно зафиксировать, что незавершённый ритуал после unload/restart всегда неактивен, предметы не скрыты; откат после новых данных — только полный backup.

Разрешено: только новый `docs/MIGRATION_0.3.4.md`.
Запрещено: игровой код, ресурсы, PLAN/NEXT, остальные документы и Gradle.
Готовность: однозначный принятый контракт реализации и миграции по всем перечисленным областям.
Проверки: `git diff --check -- docs/MIGRATION_0.3.4.md`, проверка ссылок и итогового diff.

## 3. A — исправление отображения 0.3.3 (интегрируется первым)

Зависимость: принятый MIGRATE. После интеграции A остальные разработчики используют новый базовый HEAD.

Установить причину тёмных предметов до исправления: проверить реальный `lightCoords`, освещение, transforms и render state; не маскировать дефект случайной яркостью. Если вид полностью задан текстурой, не менять её и зафиксировать доказательство в отчёте/тесте. Уменьшить плотность и яркость лучей: тонкие разреженные точки в цвете мастера вместо сплошных белых END_ROD-крестов; траектория не пересекает centre item и предметы пьедесталов. Не ломать существующие client renderer/update packets.

Добавить client-сценарии и новые PNG: пустая конструкция; предметы без лучей; предметы с лучами; centre item крупно; ночь; день/ночь без потери читаемости. Просматривать только новые PNG.

Разрешено: `src/client/java/dev/veldar/crucible/*.java`; `src/gametest/java/dev/veldar/test/CrucibleClientGameTest.java`; новый `src/main/java/dev/veldar/crucible/CrucibleVisuals.java`; при необходимости точечно `CrucibleBlockEntity.java`, `PedestalBlockEntity.java` только для передачи master colour/визуального триггера без rite state; новые client-test resources под `src/gametest/resources/assets/veldar-test/crucible/`.
Запрещено: движок обряда, остальные main/server файлы, общие регистрации тестов, lang/docs/Gradle, изменение текстур без доказанной необходимости.
Готовность: причина затемнения доказана и устранена либо доказано, что это сама текстура; новые кадры читаемы днём/ночью, лучи не закрывают предметы; старые пакеты и renderer API сохранены.
Проверки: `./gradlew compileJava compileClientJava compileGametestJava`; изолированный client test/PNG-сценарий задачи, если доступен без полного прогона; `git diff --check`.

## 4. B — одиночный маршрут к резерва 30

Зависимости: принятый MIGRATE и интегрированный A. Можно параллельно с C/D/E при соблюдении файловых границ.

Реализовать перенос 0.3.6: «Ночь у чужого огня» +3 за лагерь, максимум четыре разных лагеря по `#minecraft:abandoned_camp`; «Якорь» +5; persistent состояние после перезагрузки; идемпотентность повторного обряда; включение вкладов в reserve/growth без изменения старых форматов сверх принятой миграции. Не выдумывать плотность лагерей: оставить риск непроверенной доступности в реальных мирах. ROADMAP обновляет E, не B.

Обязательная матрица: тир памяти 0–3 × лагеря 0–4 × якорь 0/1; у каждого тира есть одиночный маршрут R≥30; прежний максимум 27 не конечный потолок. Проверить restart и повтор без повторной награды.

Разрешено: `src/main/java/dev/veldar/mana/ManaRules.java`, `ManaService.java`; `src/main/java/dev/veldar/data/ManaGrowth.java`, `VeldarAttachments.java`; новые `src/main/java/dev/veldar/mana/reserve/*.java`; `src/gametest/java/dev/veldar/test/ManaGrowthGameTest.java` и новый `ReserveSourcesGameTest.java`; новые synthetic resources только под `src/gametest/resources/data/veldar-test/reserve/`.
Запрещено: crucible/ritual/master код, `Veldar.java` (регистрация из `ManaService.init`), общие lang/docs/Gradle/fabric.mod.json, плотность мира без измерения.
Готовность: оба источника сохраняются и идемпотентны, вся матрица зелёная, одиночные маршруты доказаны тестами.
Проверки: `./gradlew compileJava compileGametestJava processGametestResources`; изолированный server test задачи, если доступен; `git diff --check`.

## 5. C — данные десяти мастеров

Зависимости: принятый MIGRATE и интегрированный A. Можно параллельно с B/D/E.

Добавить `data/veldar/ritual/<master>_stage_2.json` для всех десяти: `reserve_gate=30`; `mana_percent=35`, фактическая плата `ceil(0.35R)`, минимум 3; соответствующий дар; север Дар, восток Сплав = 2 железных слитка, юг Память = 6 гнилой плоти, запад Рука = подписанная владельцем книга; `shards_enabled=false`; разблокировка второй силы через существующий каркас 0.3.2 без реализации её ACTIVE-эффекта. Гул Земли: 16 гнилой плоти Дар плюс отдельно 6 Память. Все предметы проверить в Minecraft 26.3. Ошибочные JSON безопасно отклоняются, `/reload` атомарно публикует полную валидную таблицу либо сохраняет прежнюю.

Дар stage 2 по аудиту: Железное Сердце — колокол ×1; Ночница — резная тыква ×1; Буревестник — козий рог ×1; Звездопад — звезда фейерверка ×3; Суховей — плачущий обсидиан ×2; Змееуст — стрела с ядом ×8; Полоз — золотой слиток ×10; Бурелом — золотое яблоко ×1; Гул Земли — гнилая плоть ×16; Путеводная Звезда — осколок аметиста ×16.

Разрешено: новые `src/main/java/dev/veldar/ritual/*.java` только loader/table/validation API; новые `src/main/resources/data/veldar/ritual/*_stage_2.json`; новые необходимые item tags только под `src/main/resources/data/veldar/tags/item/ritual*/**`; `src/gametest/java/dev/veldar/test/MasterItemsGameTest.java` и новый `RitualDataGameTest.java`; synthetic bad/good JSON под `src/gametest/resources/data/veldar-test/ritual/`.
Запрещено: crucible engine, mana/reserve, команды/lang/docs/Gradle/Veldar.java, осколки в цене, эффекты сил.
Готовность: десять валидных JSON и loader API готовы для D; все item id существуют; malformed/unknown/wrong count/duplicate/missing master отклоняются без падения и без частичной публикации.
Проверки: `./gradlew compileJava compileGametestJava processResources processGametestResources`; JSON parse и изолированные data tests; `git diff --check`.

## 6. D — движок обряда

Зависимости: принятый MIGRATE; интегрированный A; API C согласован по PLAN. B может разрабатываться параллельно: D использует только существующие публичные `ManaRules`/`ManaService`, новый +8 оформляет через собственный rite API без редактирования файлов B.

Реализовать весь движок из раздела 1: ПКМ пустой рукой; порядок проверок; transient claims Горнила/используемых пьедесталов и запрет ручного изменения; последовательные цветные лучи через `CrucibleVisuals`; визуальный эфир без постепенного списания; поднятие вещи; около 160 тиков; единственный nonce-guarded atomic commit; повторные проверки; точные shrink; promote; +8 и пустая новая глубина; Зарубка/title/тексты через ключи E; keybind future Recall и контракт 60 секунд; все бесплатные отмены и платные срывы; помощники и точное распределение; очистка claims при любом исходе. Не сохранять transient state, не скрывать предметы после restart/unload. Не создавать параллельный формат хранения и automation API. Development debug API `state|abort|seed` предоставить E; seed только событийный, без механик 0.7.

Тесты: все десять solo stage-2 smoke; 1/2/4 игрока и точные взносы; ворота 27/29/30; R=30/32/38/49; успех/повтор/двойной клик; нехватка в последнем тике; выход помощника; смерть/урон моба/PvP; разрушение Горнила/пьедестала; unload/restart; два Горнила с общим пьедесталом; hopper/dispenser; часть stack; отсутствие lost/hidden/duplicated items; старый мир 0.3.3; чужая вещь/двойник не получают силу. Ошибочные JSON покрыты C. Не ослаблять старые тесты.

Разрешено после интеграции A: `src/main/java/dev/veldar/crucible/**`; `src/main/java/dev/veldar/Veldar.java`; `src/main/java/dev/veldar/master/MasterService.java` только необходимый atomic promote/Зарубка/notification seam; новые `src/main/java/dev/veldar/rite/crucible/**`; `src/gametest/java/dev/veldar/test/CrucibleGameTest.java`, `CrucibleIntegrationGameTest.java`, `CrucibleTestUtil.java`; новые `CrucibleRite*GameTest.java`; synthetic rite resources под `src/gametest/resources/data/veldar-test/crucible-rite/`.
Запрещено: файлы B/C/E, `src/main/java/dev/veldar/ritual/**` loader, lang, docs, Gradle, общий fabric.mod.json, реальные ACTIVE-эффекты/Призыв/холод/осколки.
Готовность: все обязательные сценарии зелёные; commit невозможен частично или дважды; claims не утекают; предметы не теряются/не дублируются/не остаются скрытыми.
Проверки: `./gradlew compileJava compileGametestJava processGametestResources`; изолированные server tests задачи; `git diff --check`.

## 7. E — команды, тексты, регистрация и документация

Зависимости: принятый MIGRATE; публичные debug API D и имена тестовых классов B/C/D согласованы PLAN; интегрируется после кода.

Добавить только development `/veldar-dev crucible state|abort|seed`: state = фаза/claims/abort flags; abort = бесплатная отмена; seed = событийный seed без механик 0.7. Добавить ru_ru/en_us тексты (русские в обоих по конвенции), все строки отказа до 55 знаков, title/вторая сила/future Recall keybind. Зарегистрировать новые тестовые классы. Поднять версию до 0.3.4.

Обновить ROADMAP: 0.3.4 реализовано по факту, лагеря/якорь перенесены из 0.3.6 без дублирующего будущего шага. Обновить GORNILO_UPGRADE, dev/GORNILO_UPGRADE, CHECKLIST и NEXT фактическим состоянием, риском непроверенной плотности лагерей, отсутствием реальных вторых ACTIVE-эффектов/Призыва/холода и автоматическим характером проверок. Не менять принятую MIGRATION; ошибки возвращать автору.

Разрешено: `src/main/java/dev/veldar/command/VeldarCommands.java`, новый `src/main/java/dev/veldar/command/CrucibleDevCommand.java`; `src/main/resources/assets/veldar/lang/{ru_ru,en_us}.json`; `src/gametest/resources/fabric.mod.json`; `src/gametest/java/dev/veldar/test/LangGameTest.java` только новые ключи без ослабления; `gradle.properties`; `docs/ROADMAP.md`, `docs/CHECKLIST.md`, `docs/GORNILO_UPGRADE.md`, `docs/dev/GORNILO_UPGRADE.md`; `NEXT.md`.
Запрещено: игровой движок/loader/mana/renderers, PLAN/MIGRATION, пользовательские документы, старые тесты кроме перечисленного LangGameTest.
Готовность: development-only команда работает через D API; версии и документация соответствуют факту; нет дублирующего 0.3.6; jar будет `veldar-0.3.4.jar`.
Проверки: `./gradlew compileJava compileGametestJava processResources processGametestResources`; JSON parse, проверка ссылок/версий и длины строк; `git diff --check`.

## 8. Интеграционные проверки

`./gradlew tasks --group verification` выполнен один раз: настроены `check`, `test`, `validateAccessWidener`; отдельный линтер не обнаружен. Не повторять discovery.

После интеграции один раз, затем один раз после каждого полного круга исправлений ревью:
1. `git diff --check`.
2. `./gradlew clean build`.
3. `./gradlew runClientGameTest`.
4. Просмотреть только PNG, созданные новыми client tests.
5. Проверить `build/libs/veldar-0.3.4.jar`, `build/test-results/gametest/junit.xml`, остальные JUnit-отчёты и `git status`.

Красные проверки возвращаются разработчику до ревью. Тесты не ослаблять. Живая игра с друзьями не проводится.

## 9. Ревью и исправления

После зелёных проверок новый high-reasoning ревьюер получает только PLAN.md, полный diff `db25c4f..HEAD` и результаты проверок, без рассуждений разработчиков. Формат: `blocker|major|minor`, файл и строка, что исправить. Отдельно: атомарность, сохранность вещей, права, одиночная достижимость, взносы помощников, читаемость новых PNG.

Blocker/major исправляют разработчики; minor записываются в отчёт. После полного круга исправлений один раз повторить полные проверки и вызвать свежее ревью. Максимум 3 круга. Если после третьего остались blocker/major — не пушить.

## 10. Git и итог

Перед push полный зелёный прогон итогового дерева и чистое ревью обязательны. Push только `origin/feature/0.3.4-crucible-stage-2`, дождаться зелёного GitHub CI. Не мержить в `main`, не создавать тег/release.

Итог: реализация; причина и исправление визуального дефекта; хэши и ссылка на ветку; проверки/CI; риски/minor; обязательный раздел «Что сделалось в версии 0.3.4». Прямо указать, что проверки автоматические, игра с друзьями не проводилась.
