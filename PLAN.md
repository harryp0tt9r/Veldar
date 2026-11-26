# PLAN: шаг 0.3.3 «Малое Горнило I»

Статус: единственный источник правды для агентов этого цикла.
Ветка интеграции: `feature/0.3.3-small-crucible`.
База: актуальный `origin/feature/0.3.2-upgrade-framework`, коммит `3f9ccbc5c9cb4b5fab53da81771c25e10bb0a93e`.
Предусловие выполнено: HEAD совпадает с origin, push 0.3.2 завершён, GitHub Actions `build` зелёный: https://github.com/harrypotterrust-del/Veldar/actions/runs/45904802144.

## 1. Цель и строгие границы

Реализовать только `0.3.3` из `docs/ROADMAP.md`:

- блоки `veldar:crucible` и `veldar:pedestal`, их block entity и регистрацию;
- временный рецепт Горнила: ровно 4 железных слитка и 1 доменная печь;
- один слот настоящей вещи мастера на Горниле и отображение этой вещи;
- четыре позиции пьедесталов кольцом: север/восток/юг/запад, на том же Y, дистанция 2–4, на каждой стороне ближайший;
- чтение и ручное помещение/изъятие предметов на пьедесталах без Container/WorldlyContainer/Fabric Storage;
- визуальные лучи подношений без расхода предметов и без движка обряда;
- личное persistent-хранилище предметов/осколков по UUID игроков;
- защита обоих блоков от разрушения в фазе `veldar:gate`;
- вещь на Горниле как заглушка: никакого повышения ступени, выдачи сил, списания эфира или подношений;
- спайки и одностраничный итог в `NEXT.md`: предмет на пьедестале, автор `written_book_content`, пакеты title/subtitle, `extractRenderState`, срок привязки выброса.

Запрещено: движок обряда и фактический подъём на ступень 2; ворота 30; плата эфиром; помощники; атомарное списание; срывы; вторые силы; Призыв; холод; лагеря; якорь; Сверка; неустойчивость; доводки; содержимое 0.3.4+; любые балансные правки. Недостижимость ворот 30 фиксируется как риск перед 0.3.4, но не исправляется в этом шаге.

Не редактировать, не коммитить и не удалять пользовательские незакоммиченные документы: `AGENTS.md`, `docs/FINALE_CONCEPT.md`, `docs/LORE.md`, `docs/README.md`, `docs/BALANCE_AUDIT_BEF91EC.md`, `docs/GRIDLOCK_DIGEST.md`, `docs/GRIDLOCK_VIDEOS.md`, `docs/LORE_CLOSING_PROPOSAL.md`, `docs/LORE_LEDGER.md`, `docs/LORE_V2_BRIEF.md`, `docs/apodictic/`, `docs/archive/LORE_v1_2026-10-27.md`. `docs/BALANCE_AUDIT_BEF91EC.md` разрешено только читать; включать его в любой коммит запрещено.

Не работать в `main`, не делать force-push. Каждый разработчик — отдельный агент с medium reasoning, отдельный worktree и собственная ветка. Ревьюер — новый агент со свежим контекстом и high reasoning. Всем агентам: работать молча, без промежуточных комментариев; начать с `git diff` по своей задаче; читать только разрешённые файлы, прямые зависимости и документы требований; запускать проверки задачи; делать мелкие коммиты `0.3.3: ...` без соавторства. Задачи не пересекаются по файлам.

## 2. MIGRATE-0.3.3 — совместимость до кода

Исполнитель: отдельный агент, до SPIKE и всех разработчиков.

Использовать принятые выводы `docs/MIGRATION_0.3.2.md` и фактический diff `bef91ec..3f9ccbc`; не анализировать повторно неизменённые форматы. Проанализировать только новые/изменяемые 0.3.3 области и их прямые зависимости. Результат — `docs/MIGRATION_0.3.3.md` со ссылками на фактический код/API:

- breaking changes и границы совместимости Java API;
- NBT/codecs блоков, block entity и личных хранилищ; deterministic round-trip, defaults и обработка битых данных;
- загрузка миров 0.3.2, поведение после перезагрузки/выгрузки чанка, backup и честные условия отката;
- клиент/сервер, block-entity update packets, title/subtitle, отсутствие новых несовместимых пакетов либо их точный контракт; неизменный строгий `VersionCheck`;
- регистрация блоков/items/block entities, client renderer и `extractRenderState`;
- временный recipe, loot, datapack и `/reload`;
- обязательные автоматические проверки, включая старый мир, сеть и отсутствие потери/дублирования;
- риск: при текущем естественном потолке резерва 27 ворота 30 недостижимы; это не разрешение реализовать лагеря/якорь или менять баланс.

Разрешено: только новый `docs/MIGRATION_0.3.3.md`.
Запрещено: игровой код, ресурсы, `PLAN.md`, `NEXT.md`, остальные документы и Gradle.
Готовность: документ даёт однозначный контракт реализации и миграции по каждой области; никакого игрового кода.
Проверки задачи: `git diff --check -- docs/MIGRATION_0.3.3.md`, проверка относительных ссылок и просмотр итогового diff документа.

## 3. SPIKE-0.3.3 — API 26.3 и NEXT

Зависимость: принятый MIGRATE-0.3.3. Выполняется до production-кода.

Проверить на реальных jar/source 26.3 и Fabric API 0.162.0, при необходимости временными некоммиттируемыми probe-файлами только в `build/`:

- ручное чтение/запись ItemStack в block entity пьедестала, update packet и поведение при разрушении;
- `DataComponents.WRITTEN_BOOK_CONTENT`, получение автора подписанной книги и отличие никнейма от UUID;
- точные классы/конструкторы title/subtitle пакетов и серверную отправку;
- сигнатуру `BlockEntityRenderer`, `createRenderState`, `extractRenderState`, submit item model;
- `ItemEntity.setTarget(owner)`, фактический срок/область привязки и ограничения защищённого выброса;
- доступный particle API для лучей и границы client-only кода.

Разрешено: только новый `NEXT.md`; временные probe-файлы в `build/` не коммитить и удалить после проверки.
Запрещено: production-код, ресурсы, `PLAN.md`, миграционный и остальные документы, Gradle.
Готовность: `NEXT.md` не длиннее одной страницы, содержит подтверждённые сигнатуры/решения, непроверенное явно помечено и не выдаётся за факт.
Проверки задачи: probe compile/smoke там, где применимо; `git diff --check -- NEXT.md`; чистый diff кроме NEXT.

## 4. CORE-0.3.3 — блоки, состояние, взаимодействие и server tests

Зависимости: принятые MIGRATE и SPIKE.

Реализовать:

- регистрацию двух блоков, block items, block entities и creative-tab entries; immovable blocks с корректными drops;
- `CrucibleBlockEntity`: один ItemStack, личные запасы по UUID с детерминированным сохранением, update tag/packet, setChanged/sendBlockUpdated; никакого ритуального состояния;
- `PedestalBlockEntity`: один ItemStack, persistence и клиентская синхронизация;
- фиксированный layout N/E/S/W на дистанциях 2–4 с ближайшим пьедесталом на стороне, без box scan и без принудительной загрузки чанков;
- серверные hand interactions: владелец кладёт/забирает настоящую вещь; чужие/двойники/пустые записи не дают обхода; пьедесталы принимают/отдают предметы без дублирования; повторные и одновременные действия идемпотентны на server thread;
- личный запас предметов/осколков по игрокам, без смешивания UUID и без потери при restart/chunk unload; автоматизация не имеет доступа;
- один защищённый путь drops при разрешённом разрушении, включая centre item и личные запасы; `setTarget(owner)` по результатам SPIKE; никаких двойных vanilla/custom drops;
- `PlayerBlockBreakEvents.BEFORE` в фазе `veldar:gate`: в этой фазе оба блока защищены от разрушения согласно принятому контракту прав владельца/admin; другие слушатели не ослабляются;
- particle-only лучи от заполненных пьедесталов к Горнилу по явному безопасному триггеру, без скрытия/перемещения/расхода ItemStack и без фазы обряда;
- временный shapeless recipe Горнила из 4 `minecraft:iron_ingot` + 1 `minecraft:blast_furnace`; рецепт пьедестала не выдумывать;
- минимальные рабочие blockstate/model/item/loot/lang ресурсы; русские строки в `ru_ru.json` и `en_us.json` по конвенции проекта;
- server game tests в новых классах: установка/разрушение, restart-модель через реальное сохранение и новое чтение, действия чужих игроков, chunk unload, дублирование/потеря, заполненные пьедесталы, recipe, NBT/update sync и лучи без расхода. Не регистрировать классы в общем `fabric.mod.json` — это задача TEST.

Разрешено:

- новые `src/main/java/dev/veldar/crucible/*.java`;
- `src/main/java/dev/veldar/Veldar.java`;
- `src/main/java/dev/veldar/item/VeldarBlocks.java`, `VeldarItems.java`, `VeldarCreativeTab.java`;
- новые ресурсы crucible/pedestal под `src/main/resources/assets/veldar/{blockstates,models,items,textures}/`;
- только новые ключи в `src/main/resources/assets/veldar/lang/ru_ru.json` и `en_us.json`;
- новые `src/main/resources/data/veldar/recipe/crucible.json` (или фактический каталог recipe API 26.3), `src/main/resources/data/veldar/loot_table/blocks/{crucible,pedestal}.json`;
- новые `src/gametest/java/dev/veldar/test/CrucibleGameTest.java` и `CrucibleTestUtil.java`;
- новые synthetic test resources только под `src/gametest/resources/data/veldar-test/crucible/`;
- при интеграционных красных проверках только точечные обновления `LangGameTest.java` и `MasterItemsGameTest.java`, учитывающие два новых блока без ослабления прежних утверждений.

Запрещено: client source set, `VeldarClient.java`, общий `src/gametest/resources/fabric.mod.json`, другие существующие тесты, сетевые payload 0.3.2, документы, Gradle, балансные JSON.
Готовность: все перечисленные server-сценарии реализованы без ослабления старых тестов; публичные API для CLIENT зафиксированы в отчёте; мелкие коммиты `0.3.3: ...`.
Проверки задачи: `./gradlew compileJava compileGametestJava processResources`, JSON parse новых ресурсов, `git diff --check`; полный build/game-test не запускать.

## 5. CLIENT-0.3.3 — отображение и client test

Зависимость: CORE интегрирован; использовать только его публичные API и выводы SPIKE.

Реализовать client-only renderer с `createRenderState`/`extractRenderState` для вещи на Горниле; при необходимости разделяемый renderer предмета пьедестала. Не вычислять серверные правила на клиенте и не передавать личные запасы других игроков. Зарегистрировать renderer в `VeldarClient`. Particle beams остаются server-driven; клиент не создаёт отдельный сетевой протокол.

Добавить изолированный client game test: реальная установка вещи и заполненные пьедесталы, извлечение render state, кадр с вещью и лучами, завершение двух клиентских входов без сетевых ошибок. Создать только нужные новые PNG с говорящими именами; старые PNG не пересматривать. Не регистрировать класс в общем `fabric.mod.json`.

Разрешено:

- новые `src/client/java/dev/veldar/crucible/*.java`;
- `src/client/java/dev/veldar/client/VeldarClient.java`;
- новый `src/gametest/java/dev/veldar/test/CrucibleClientGameTest.java`;
- новые client-test resources только под `src/gametest/resources/assets/veldar-test/crucible/`.

Запрещено: main/server код CORE, ресурсы production, существующий `VeldarClientGameTest.java`, общий `fabric.mod.json`, документы, Gradle.
Готовность: renderer работает через актуальный API 26.3, тест проверяет кадр и сетевой вход, никакого gameplay повышения ступени; коммиты `0.3.3: ...`.
Проверки задачи: `./gradlew compileClientJava compileGametestJava`, `git diff --check`; полный client game-test только на интеграции.

## 6. TEST-0.3.3 — регистрация и пробелы интеграционных сценариев

Зависимости: CORE и CLIENT интегрированы.

Зарегистрировать `CrucibleGameTest` и `CrucibleClientGameTest` в существующих списках entrypoints. В новом `CrucibleIntegrationGameTest.java` закрыть только фактически оставшиеся обязательные сценарии: реальное сохранение/новое чтение, выгрузка чанка, чужой игрок, полный круг, recipe, double-click/break dup, сетевые update packets. Не дублировать уже зелёные тесты и не менять их утверждения.

Разрешено: `src/gametest/resources/fabric.mod.json`, новый `src/gametest/java/dev/veldar/test/CrucibleIntegrationGameTest.java`.
Запрещено: production-код, существующие тесты и resources, документы, Gradle.
Готовность: все новые тестовые классы зарегистрированы, покрытие соответствует MIGRATE/PLAN, старые списки не сокращены; коммит `0.3.3: ...`.
Проверки задачи: `./gradlew compileGametestJava processGametestResources`, JSON parse `fabric.mod.json`, `git diff --check`.

## 7. DOC-0.3.3 — версия и фактическое состояние

Зависимость: код и тесты интегрированы, до финальной проверки.

Поднять только версию мода до `0.3.3`. Обновить ROADMAP/CHECKLIST и технические заметки так, чтобы реализованный каркас был отделён от будущего обряда 0.3.4. Зафиксировать риск ворот 30 перед 0.3.4 и отсутствие живой игры с друзьями. Не менять принятые MIGRATE и NEXT; фактические ошибки возвращать их авторам.

Разрешено: `gradle.properties`, `docs/ROADMAP.md`, `docs/CHECKLIST.md`, `docs/GORNILO_UPGRADE.md`, `docs/dev/GORNILO_UPGRADE.md`.
Запрещено: код, ресурсы, `PLAN.md`, `NEXT.md`, `docs/MIGRATION_0.3.3.md`, пользовательские документы из раздела 1, балансные числа.
Готовность: jar должен называться `veldar-0.3.3.jar`; документы не заявляют обряд/ступень 2/живой плейтест; коммит `0.3.3: ...`.
Проверки задачи: проверка ссылок и упоминаний версии, `git diff --check`; полный прогон выполняется один раз на итоговом дереве.

## 8. Интеграционные проверки

`./gradlew tasks --group verification` уже выполнен один раз на базе: настроены `check`, `test`, `validateAccessWidener`; отдельный линтер не обнаружен. Не повторять discovery без необходимости.

После интеграции один раз, затем один раз после каждого полного круга исправлений ревью:

1. `git diff --check`.
2. `./gradlew clean build` (включает server game-tests и `verifyNestedGraves`).
3. `./gradlew runClientGameTest`.
4. Просмотреть только PNG, созданные новыми client tests.
5. Проверить `build/libs/veldar-0.3.3.jar`, `build/test-results/gametest/junit.xml`, остальные JUnit-отчёты и `git status`.

Красные проверки возвращаются соответствующему разработчику до ревью. Тесты и старые утверждения не ослаблять. Живой плейтест не проводится и не заменяет автоматические проверки.

## 9. Ревью и исправления

После зелёных проверок новый high-reasoning агент со свежим контекстом получает только `PLAN.md`, полный diff `3f9ccbc..HEAD` и результаты проверок, без рассуждений разработчиков. Формат каждого замечания: `blocker|major|minor`, файл и строка, что исправить.

Blocker/major исправляют соответствующие разработчики в своих разрешённых файлах; minor записываются в отчёт. После завершения всего круга один раз повторить полные проверки и вызвать свежее ревью. Максимум 3 круга. Если после третьего остались blocker/major — не пушить.

## 10. Git и итог

Мелкие коммиты `0.3.3:`; без соавторства. Перед push полный зелёный прогон итогового дерева и чистое ревью обязательны. Push только `origin/feature/0.3.3-small-crucible`, затем дождаться зелёного GitHub CI. Не мержить в `main`, не создавать тег/release.

Итог: реализация, хэши и ссылка на ветку, результаты проверок/CI, риски/minor и обязательный раздел «Что сделалось в версии 0.3.3». Прямо указать, что проверки автоматические, а игра с друзьями не проводилась. `pmset sleepnow` разрешён только после успешного push, зелёного CI, завершения всех агентов/фоновых задач и подготовки итогового отчёта.
