# PLAN: шаг 0.3.5 «Холод и Второе дыхание»

Статус: единственный источник правды для агентов цикла.
Ветка интеграции: `feature/0.3.5-cold-second-wind`.
База: `d491af4cf83f563afc387182b92e48a35a6f65e9` (`origin/feature/0.3.4-crucible-stage-2`), GitHub CI зелёный: run `46058925741`.

## 1. Общие правила

Только 0.3.5. Запрещены Мара и новые мобы, Призыв, вторые ACTIVE-эффекты, общий ребаланс сил, содержимое 0.3.6+, собственная текстура инея без доказанной невозможности vanilla. Пользовательские незакоммиченные документы лора и прочие посторонние изменения не редактировать, не коммитить, не удалять. Все агенты работают молча; разработчики — medium reasoning в отдельных worktree/ветках; ревьюер — high reasoning и свежий контекст. Не использовать ReadMediaFile и не загружать PNG в модель. Не ослаблять тесты. Не делать reset/clean/checkout с потерей изменений, force-push, merge main, tag/release.

Существующая черновая реализация в интеграционном worktree не считается принятой: разработчики получают её в свои ветки и проверяют против PLAN/MIGRATION/SPIKE, исправляют и дополняют, не повторяя сделанное. Коммиты `0.3.5: ...`, без соавторства. Каждый запускает проверки задачи.

Источник холода — только Ether/ManaRules/ManaService. Зоны: тепло `centi*100 >= max*30`; озноб ниже 30%; стынь ниже 10%; пустота `centi < 100`. `k=clamp((reserve-15)/35,0,1)`; при reserve<=15 штрафов нет, визуальное обучение остаётся. Creative/spectator без штрафов. Пустота действует сразу.

Штрафы при k=1: озноб movement -5%, exhaustion +0.02/s; стынь movement/attack_speed/block_break_speed -10%, exhaustion +0.05/s; пустота те же атрибуты -18%/-15%/-15%, exhaustion +0.09/s, платные силы отказ без списаний. Только transient attribute modifiers с replace/update, без накопления и изменения base; очистка при выходе зоны, смерти, leave и server stop. «Ложе греет» 60 s после respawn и успешного stage rite отключает только штрафы, визуальная зона сохраняется. Наш холод никогда не задаёт ticksFrozen и не наносит урон; powder snow, leather armor и vanilla freezing остаются независимыми.

Второе дыхание: reserve>=60, rate x1.2 только при Ether<90%, исчезает при reserve<60, одно сообщение при открытии, `max(Hearth,1.2)`, числа JSON. `/veldar mana stats` содержит долю времени холода.

HUD: предпочтителен vanilla powder-snow/frost renderer и текстура с нашим уровнем, без server ticksFrozen. Если SPIKE докажет невозможность — тонкий renderer только поверх vanilla texture. Не копировать HUD. Нет MobEffect icons. Холод в существующем SignRow, общий предел 6, вытесняет последний master sign. Сохранить ManaHud. Выдох/звук/пульсация только по MANA_CORE и лёгким переиспользованием. Расширять существующий ManaPayload, не создавать параллельную сеть. Transient overlay/warm timers не сохранять; Ether сохраняется.

## 2. MIGRATE-0.3.5 — до игрового кода

Отдельный агент. Только `docs/MIGRATION_0.3.5.md`: совместимость мира/API 0.3.4; сеть и VersionCheck; отсутствие сохранения transient visual state; обратно совместимое расширение ManaPayload; vanilla freezing/powder snow/leather/damage; JSON/datapack/reload; обязательные проверки. Проверки: `git diff --check -- docs/MIGRATION_0.3.5.md`, ссылки и diff. Новый код только после принятия.

## 3. SPIKE — Minecraft 26.3 vanilla cold visuals

Отдельный агент, можно параллельно MIGRATE. Найти фактический powder-snow frost renderer, доказать возможность вызова с нашим percent/alpha без ticksFrozen, проверить sounds/safe effects. Записать доказанные API и выбранный путь в `NEXT.md`, не игровой код. Только `NEXT.md`. Проверки: ссылки на реальные mapped classes/methods и `git diff --check -- NEXT.md`.

## 4. CORE — серверные правила и данные

Зависимости: принятые MIGRATE/SPIKE. Начать с черновых core-файлов интеграционного дерева.

Разрешено: `src/main/java/dev/veldar/mana/**`, `src/main/java/dev/veldar/master/MasterService.java`, `src/main/java/dev/veldar/net/ManaPayload.java`, `src/main/java/dev/veldar/power/table/PowerRules.java`, `src/main/resources/data/veldar/veldar/power_rules.json`, `src/gametest/java/dev/veldar/test/ChillGameTest.java`, `ManaStatsGameTest.java`, `PowerTableGameTest.java`; новые test-only helpers в `src/gametest/java/dev/veldar/test/Chill*`. Запрещены client, commands/lang, регистрации и docs.

Готовность и обязательные тесты: точные 30/10/1; k и reserve<=15; все модификаторы, снятие и 1000 тиков без суммирования; переходы туда/обратно; warm после смерти/обряда; void блокирует paid powers без скрытого debit; second wind 59/60, точная 90%, снятие вещи, max(Hearth,1.2); Ether relog/restart, transient не persistent; creative/spectator; отсутствие нашего freezing damage и неизменный powder snow; два клиента одинаковое состояние; reload только валидные параметры, bad JSON отклонены; старый мир 0.3.4; старые Mana/Powers/Crucible не ослаблены. Проверки: compileJava/compileGametestJava/processResources/processGametestResources, изолированные server tests, `git diff --check`.

## 5. CLIENT — vanilla overlay и существующий HUD

Зависимости: принятые MIGRATE/SPIKE, согласованный ManaPayload. Начать с черновых client-файлов интеграционного дерева.

Разрешено: `src/client/java/dev/veldar/client/ChillOverlay.java`, `ManaHud.java`, `SignRow.java`, `VeldarClient.java`, `ClientMana.java` только при необходимости; новые `src/gametest/java/dev/veldar/test/ChillClient*GameTest.java`; новые test resources только для этих сценариев; три существующих sign PNG. Запрещены server rules, commands/lang/docs/Gradle и собственная frost texture.

Готовность: vanilla frost/powder-snow overlay по зонам, до 6 знаков с вытеснением последнего master, флакон читаем по коду/геометрии, creative/spectator без штрафного overlay, vanilla powder snow визуально независим. Обязательные PNG: warm, chill, frost, void, day/night, bed-warm, cold + 6 signs + flask, vanilla powder snow separately. PNG создаются тестами и их наличие проверяется автоматически; не открывать моделью, визуальная проверка ручная. Проверки: compileClientJava/compileGametestJava/processGametestResources, client test задачи, наличие PNG, `git diff --check`.

## 6. TEXTS — команды, lang, регистрация

Зависимости: CORE API; параллельно CLIENT без пересечений. Начать с черновых command/lang изменений.

Разрешено: `src/main/java/dev/veldar/command/CommandTexts.java`, `ManaCommands.java`, `src/main/java/dev/veldar/text/Texts.java`, lang ru_ru/en_us, `src/gametest/resources/fabric.mod.json`, при необходимости только новый stats test helper. Запрещены game rules/client/docs/Gradle. Готовность: stats и сообщения, тестовые классы зарегистрированы. Проверки: compileJava/compileGametestJava/processResources/processGametestResources, JSON parse, `git diff --check`.

## 7. Интеграция и ревью

Discovery выполнен один раз: `check`, `test`, `validateAccessWidener`; отдельного линтера нет. После интеграции и после каждого полного круга исправлений: `git diff --check`; `./gradlew clean build`; `./gradlew runClientGameTest`; итоговый JAR, все JUnit reports, наличие обязательных новых PNG и git status. PNG не просматривать моделью. Красное вернуть разработчику до ревью.

Свежий high-reasoning ревьюер получает только PLAN, полный diff `d491af4..HEAD` и результаты проверок. Формат `blocker|major|minor`, файл/строка, исправление. Отдельно ticksFrozen independence, отсутствие damage/powder side effects, очистка modifiers, пороги/second wind, sync, PNG presence. PNG readability не считать проверенной. Blocker/major исправить разработчиками; полные проверки и свежее ревью после каждого круга, максимум 3. После третьего blocker/major — не push.

## 8. Публикация

Только после зелёного итогового дерева и чистого ревью: version 0.3.5, фактические ROADMAP/MANA_CORE/dev MANA_CORE/CHECKLIST/NEXT, push только `origin/feature/0.3.5-cold-second-wind`, дождаться зелёного CI итогового HEAD. Не merge main, не tag/release. В итоге явно: проверки автоматические, игра с друзьями не проводилась; PNG созданы, ручной просмотр не выполнен из-за HTTP 400.
