# PLAN: шаг 0.3.2 «Набор улучшений»

Статус: единственный источник правды для агентов этого цикла.
Ветка интеграции: `feature/0.3.2-upgrade-framework`.
База: `origin/feature/0.3.1-playtest-baseline`, коммит `bef91ec`.

## 1. Цель и строгие границы

Реализовать только `0.3.2` из `docs/ROADMAP.md`:

- необязательные поля `tuning` и `peak` в `MasterEntry` с чтением старых миров;
- `MasterService.promote` как общий путь повышения ступени и добавления tuning;
- административную `/veldar tune <master> <tuning|all> [force]`;
- чтение и объединение `adds` из `data/<namespace>/upgrade/*.json` (встроенный путь — `data/veldar/upgrade/*.json`) для полученных ступеней и tuning;
- необязательную настройку `skill` у определения силы;
- необязательное условие `requires_tuning` у `PowerGrant`;
- переключение skill только сочетанием H с присевом, без изменения обычного H.

Запрещено: Горнило и его обряды, ступень 2 как игровой контент, вторые силы, холод, лагеря, Призыв, `0.3.17` (выбранные улучшения в `ArtifactData`, повышение `ArtifactSchema`, экран/загрузка улучшений) и любые последующие шаги. Не менять балансные числа, цены, перезарядки, параметры существующих сил или их штатную выдачу. Не добавлять новые игровые tuning во встроенные данные: поведение проверяется синтетическими game-test данными.

Пользовательские незакоммиченные документы лора и исследований не редактировать, не добавлять в коммиты и не удалять: `docs/FINALE_CONCEPT.md`, `docs/LORE.md`, `docs/README.md`, `docs/GRIDLOCK_DIGEST.md`, `docs/GRIDLOCK_VIDEOS.md`, `docs/LORE_CLOSING_PROPOSAL.md`, `docs/LORE_LEDGER.md`, `docs/LORE_V2_BRIEF.md`, `docs/apodictic/`, `docs/archive/LORE_v1_2026-10-27.md`.

Не работать в `main`, не делать force-push. Каждый разработчик — отдельный агент с medium reasoning, отдельный worktree и собственная ветка. Всем агентам: работать молча, без промежуточных комментариев; не выходить за разрешённые файлы.

## 2. MIGRATE-0.3.2 — совместимость до кода

Исполнитель: отдельный агент, до всех разработчиков.

Проанализировать фактический код и доказать выводы ссылками на файлы/методы: `MasterRegistry` и `MasterEntry`, сохранение `peak`/`tuning`, defaults и частичное декодирование старых записей, смена владельца и переиздание, `MasterViewPayload` и сеть, `VersionCheck`, `ArtifactSchema.CURRENT` и `MasterRegistry.FORMAT`, JSON и datapack `/reload`, команды/права, старые миры, тестовые контракты. Отдельно решить, нужен ли новый reload listener или безопасное расширение текущего. Не повышать схемы без доказанной необходимости. Выписать breaking changes, обратную совместимость, обязательные миграции (если есть) и проверки.

Разрешено: только новый `docs/MIGRATION_0.3.2.md`.
Запрещено: весь код, `PLAN.md`, остальные документы, Gradle и ресурсы.
Готовность: документ содержит доказанный вердикт по каждой области, точные требования к defaults/границам и `/reload`; никакого игрового кода.

## 3. STATE-0.3.2 — состояние, promote и данные upgrade

Зависимость: принятый MIGRATE-0.3.2.

Реализовать:

- `MasterEntry`: необязательные `tuning` (детерминированный набор технических id) и `peak`; отсутствующий `peak` читается как текущая `stage`, отсутствующий `tuning` — пусто. Обновить все конструкторы/copy-методы так, чтобы поля не терялись. Не менять `MasterRegistry.FORMAT`, `ArtifactData` и сетевой `MasterViewPayload` без доказанной необходимости.
- `MasterRegistry`: атомарные/идемпотентные операции для promote, повышение revision только при реальном изменении, `peak >= stage`, сохранение `peak` и `tuning` при смене владельца; переиздание не должно незаметно переносить чужой прогресс без явно задокументированного решения миграционного анализа.
- `MasterService.promote`: общий API для stage/tuning с проверкой существования, границ и доступности; повторный вызов не создаёт изменений. `/veldar stage` позже переводится на него командной задачей. Зарубки добавлять только если это прямо требуется без реализации обрядов; не добавлять сообщения Призыва.
- Новый неизменяемый реестр upgrade-шагов и reload listener: файлы `data/<namespace>/upgrade/*.json`, шаги stage/tuning, списки `adds`. Порядок разблокировки — возрастание stage, затем стабильный порядок полученных tuning; списки объединяются в порядке шагов, числовые значения берёт последний разблокированный шаг. Ошибки JSON/кодека собираются и сообщаются админам/в лог без падения сервера; `/reload` атомарно заменяет опубликованную таблицу и инвалидирует loadout. Не смешивать upgrade с каркасом выбранных улучшений `0.3.17`.
- Публичный API для POWER: получить объединённые `PowerGrant` additions настоящего `MasterEntry`, список доступных tuning для подсказок, результат/ошибки reload. Зафиксировать API в отчёте агента.
- Game-тесты: старый NBT без полей, round-trip, фактическое сохранение/чтение через world `SavedDataStorage` и повторное получение после очистки ссылки (перезапуск моделируется новым чтением сохранённых данных), границы stage/peak/tuning, повторное promote, смена владельца, несколько adds и их порядок, ошибки JSON, reload и отсутствие изменений чужих записей.

Разрешено:

- `src/main/java/dev/veldar/data/MasterEntry.java`;
- `src/main/java/dev/veldar/data/MasterRegistry.java`;
- `src/main/java/dev/veldar/master/MasterService.java`;
- новые `src/main/java/dev/veldar/upgrade/*.java`;
- `src/main/java/dev/veldar/Veldar.java`;
- `src/gametest/java/dev/veldar/test/RegistryGameTest.java`;
- новые `src/gametest/java/dev/veldar/test/UpgradeGameTest.java` и `src/gametest/java/dev/veldar/test/UpgradeTestUtil.java`;
- `src/gametest/resources/fabric.mod.json` (только регистрация UpgradeGameTest);
- новые тестовые ресурсы только под `src/gametest/resources/data/veldar-test/upgrade/`.

Запрещено: команды, lang, `PowerGrant`/`PowerDef`/`LoadoutService`/`PowerDispatcher`, встроенные upgrade JSON, документация и Gradle.
Готовность: перечисленные сценарии покрыты, API опубликовано для POWER/COMMAND, `./gradlew compileJava compileGametestJava` зелёный в собственном worktree; мелкий коммит `0.3.2: ...`.

## 4. POWER-0.3.2 — adds, skill, requires_tuning и H+присев

Зависимость: STATE интегрирован; использовать только его опубликованный API.

Реализовать:

- `PowerDef`: необязательный `skill` с безопасным default и round-trip сетевого/JSON кодека; обратные совместимые вспомогательные конструкторы при необходимости.
- `PowerGrant`: необязательный `requires_tuning` как технический id tuning. Грант активен только если tuning получен и ступень позволяет этому tuning работать; чужая вещь/двойник не получают обход. Обычные гранты без поля ведут себя как раньше.
- В построении loadout объединять базовые grants с additions всех полученных шагов через STATE API; дедупликация только по явно определённому правилу данных, без потери порядка и без изменения балансных чисел.
- `skill: true` определяет поведение только при H+присев: включение/выключение через существующий `Toggles`, бесплатно и без cooldown. Обычный H сохраняет старое поведение для всех старых сил; skill не должен срабатывать от H без присева, присева без H, X/Z, удержания клавиши использования, чужой вещи, двойника, недоступной ступени или отсутствующего `requires_tuning`. Проверить взаимодействие основной руки и брони и отсутствие ложных срабатываний существующих toggle.
- Тесты: codec defaults/ошибки, один и несколько adds, requires_tuning до/после promote и после понижения/смены владельца, reload, H с присевом on/off и весь перечень ложных срабатываний, сохранение toggle после респауна. Не возвращать Подруб или другие навыки в штатные данные.

Разрешено:

- `src/main/java/dev/veldar/power/PowerDef.java`;
- `src/main/java/dev/veldar/power/PowerGrant.java`;
- `src/main/java/dev/veldar/power/LoadoutService.java`;
- `src/main/java/dev/veldar/power/PowerDispatcher.java`;
- `src/main/java/dev/veldar/power/Toggles.java`;
- `src/main/java/dev/veldar/power/table/PowerTableValidator.java`;
- `src/gametest/java/dev/veldar/test/KeyHGameTest.java`;
- `src/gametest/java/dev/veldar/test/PowerTableGameTest.java`;
- `src/gametest/java/dev/veldar/test/LoadoutGameTest.java`;
- `src/gametest/java/dev/veldar/test/DispatchGameTest.java`;
- `src/gametest/java/dev/veldar/test/TestUtil.java`.

Запрещено: файлы STATE и COMMAND, `Veldar.java`, `src/gametest/resources/fabric.mod.json`, встроенные JSON, lang, документация и Gradle.
Готовность: все перечисленные сценарии зелёные, старые game-тесты не ослаблены, compile задачи зелёные; мелкий коммит `0.3.2: ...`.

## 5. COMMAND-0.3.2 — административная команда

Зависимость: STATE и POWER интегрированы.

Реализовать `/veldar tune <master> <tuning|all> [force]` через `MasterService.promote`; `/veldar stage` перевести на тот же путь без изменения прежнего публичного поведения. Подсказки master/tuning из STATE API. Команда доступна только существующему admin predicate (`op 2` или `veldar:admin`, консоль); отсутствует у обычного игрока. Отдельные понятные результаты: успех, уже получено, неизвестный/недоступный tuning, не выдан мастер, граница stage. `all` идемпотентен и не откатывает уже полученное при частичном повторе. Не реализовывать ворота/плату Горнила: в 0.3.2 административный источник и `force` не должны выдумывать отсутствующий обряд.

Добавить русские строки в оба lang согласно проектной конвенции, обновить help без превышения существующего лимита строк. Game-тесты: права и видимость команды, синтаксис, подсказки, успех/повтор/all/force/ошибки, stage через promote, попытки действовать с чужой/невыданной вещью не меняют состояние.

Разрешено:

- новый `src/main/java/dev/veldar/command/TuneCommand.java`;
- `src/main/java/dev/veldar/command/VeldarCommands.java`;
- `src/main/java/dev/veldar/command/StateCommands.java`;
- `src/main/java/dev/veldar/command/CommandTexts.java`;
- `src/main/java/dev/veldar/command/InfoCommands.java`;
- `src/main/java/dev/veldar/text/Texts.java`;
- `src/main/resources/assets/veldar/lang/ru_ru.json`;
- `src/main/resources/assets/veldar/lang/en_us.json`;
- `src/gametest/java/dev/veldar/test/CommandsGameTest.java`;
- `src/gametest/java/dev/veldar/test/LangGameTest.java`.

Запрещено: STATE/POWER файлы, регистрация новых тестовых классов, встроенные upgrade JSON, документация и Gradle.
Готовность: сценарии команды и прав зелёные, lang тест зелёный, нет новых игровых возможностей кроме административной команды; мелкий коммит `0.3.2: ...`.

## 6. DOC-0.3.2 — версия и инструкции

Зависимость: код интегрирован и проверен.

Поднять только версию мода до `0.3.2`, не менять платформу. Обновить ROADMAP: `0.3.2` реализован, `0.3.3+` не реализованы, живой плейтест с друзьями не проводился. В CHECKLIST добавить проверяемые сценарии без отметки непроведённой живой игры. В `docs/dev/GORNILO_UPGRADE.md` привести технические заметки к фактической реализации 0.3.2 и явно отделить будущие шаги. Не редактировать миграционный документ после приёмки MIGRATE; если нужно исправить факт, вернуть его автору.

Разрешено: `gradle.properties`, `docs/ROADMAP.md`, `docs/CHECKLIST.md`, `docs/dev/GORNILO_UPGRADE.md`.
Запрещено: код, ресурсы, `docs/MIGRATION_0.3.2.md`, `PLAN.md`, пользовательские документы из раздела 1, остальные документы.
Готовность: версия и jar `0.3.2`, инструкции соответствуют коду, нет заявления о живом плейтесте; коммит `0.3.2: ...`.

## 7. Интеграционные проверки

После каждой интеграции и каждого исправления:

1. `git diff --check`.
2. `./gradlew tasks --group verification`; отдельный линтер запускать только если задача реально настроена. Не добавлять линтер/зависимости.
3. `./gradlew clean build` — включает серверные game-тесты и `verifyNestedGraves`.
4. `./gradlew runClientGameTest`; просмотреть все новые PNG и сравнить смысл клиентских сценариев.
5. Проверить `build/libs/veldar-0.3.2.jar`, JUnit-отчёт, `git status` и отсутствие посторонних файлов.

Обязательные проверяемые сценарии: сохранение после перезапуска, `/reload`, повторное повышение, смена владельца, границы stage/peak/tuning, объединение нескольких adds, ошибки JSON, права команды, чужие вещи, H+присев и отсутствие ложных срабатываний. Живой плейтест не требуется и не должен выдумываться. Красные проверки возвращаются конкретному разработчику до ревью; тесты не ослаблять.

## 8. Ревью

После зелёных проверок новый агент со свежим контекстом и high reasoning получает только `PLAN.md`, полный diff от `bef91ec` и результаты проверок. Формат каждого замечания: `blocker|major|minor`, файл и строка, что исправить. Разработчик соответствующей задачи исправляет blocker и major; minor фиксируются. После исправлений повторить проверки и свежее ревью. Максимум 3 круга; при оставшихся blocker/major push запрещён.

## 9. Git и итог

Мелкие коммиты с префиксом `0.3.2:`: план, миграция, STATE, POWER, COMMAND, DOC, отдельные исправления. Без соавторства. Push только `origin/feature/0.3.2-upgrade-framework` после зелёных проверок и чистого ревью; затем дождаться GitHub CI. Не мержить в `main`, не создавать тег/release.

Итог: реализация, хэши и ссылка на ветку, результаты проверок/CI, риски и отдельный раздел «Что сделалось в версии 0.3.2» со всеми пользовательскими изменениями. Прямо указать, что игра с друзьями не проводилась.
