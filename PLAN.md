# 0.3.7 «Калитка»: план параллельной реализации

База: `6ec839392d26ee3d66153306ce7c886faebde1a8` (`origin/feature/0.3.5-cold-second-wind`). Интеграция: `/Users/aleksandr/claude code rus/Veldar-agent-worktrees/0.3.7-wicket`, ветка `feature/0.3.7-wicket`.

Graphify построен code-only из базы (6423 узла, 34094 связи). Запросы нашли `PowerDispatcher`, `PowerEffects`, `PowerTableLoader`, `PowerRules`, `ManaService`, `CooldownService`, `CanAffect`, `SignService`, `Patrol`, `LivingEntityMixin`, `veldar.mixins.json`, `PatrolGameTest`, `PowerTableGameTest` и `VeldarClientGameTest`. Документы подтверждают hook на возвращаемом значении `LivingEntity.getVisibilityPercent(ServerLevel, Entity)` и очистку `MemoryModuleType.ATTACK_TARGET` у пиглинов и хоглинов после `Mob.setTarget(null)`.

## Общий контракт

- Существующий id силы: `veldar:wicket`; Z, stage 2, 12 эфира, 2400 тиков уже описаны в `night_hag.json`.
- Параметры в `wicket.json`: `kalitka.self_ticks=160`, `otsvet.ticks=400`, `otsvet.mult=1.5`, а также `target_range=16`, `lose_target_radius=24`, `visibility_range=2`, `particle_period=10`.
- Знаки: `veldar:wicket` («В потёмках») у цели и `veldar:otsvet` («Отсвет») у активировавшего. `Sign.NO_NUMBER`.
- Звук через новый `Ambience.WICKET_CREAK`, vanilla `block.creaking_heart.idle` при наличии в 26.3; частицы — `DustParticleOptions(0xB9C6F2)` и `ParticleTypes.SOUL_FIRE_FLAME` или безопасный близкий vanilla вариант.
- Hook: `@ModifyReturnValue` в существующем `LivingEntityMixin`. Для активной Калитки вернуть значение, ограничивающее дальность замечания двумя блоками с учётом формулы `TargetingConditions.test`; для Отсвета умножить исходное значение на `otsvet.mult`. Боссы/Хранитель фильтруются через `CanAffect.enemy(mob)`.
- Состояние transient, одно на игрока на тип; повторная активация заменяет срок без дублей. Полная очистка по сроку, смерти, выходе, смене мира и остановке сервера. Знаки удаляются вместе с состоянием.

## A — серверная механика и server-тесты

Worktree: `/Users/aleksandr/claude code rus/Veldar-agent-worktrees/0.3.7-wicket-server`; ветка `feature/0.3.7-wicket-server`.

Владеет только:

- `src/main/java/dev/veldar/patrol/Wicket.java` (новый);
- `src/main/java/dev/veldar/patrol/WicketRules.java` (новый, если нужен);
- `src/main/java/dev/veldar/mixin/LivingEntityMixin.java`;
- `src/main/java/dev/veldar/Veldar.java`;
- `src/main/java/dev/veldar/power/Ambience.java`;
- `src/main/resources/data/veldar/veldar/power/wicket.json`;
- `src/gametest/java/dev/veldar/test/WicketGameTest.java` (новый);
- при крайней необходимости новый отдельный server-test helper в `src/gametest/java/dev/veldar/test/WicketTestUtil.java`.

Не меняет lang, PNG, client-test, `PowerRules.java`, `power_rules.json`, общие test utilities, `fabric.mod.json`, `ROADMAP`, `NEXT`, `gradle.properties`. Добавляет и использует `Ambience.WICKET_CREAK` по контракту.

Обязан реализовать всю механику и обязательные server game-tests: выбор цели/fallback, оплата, отказы, cooldown, точные сроки, visibility hook, немедленное снятие цели в 24 блоках, piglin/hoglin brain, досрочный урон, Отсвет, боссы/Хранитель, неизменность MobEffect, знаки и их сроки, повторная активация, очистка и valid/invalid reload. Коммит `0.3.7: серверная механика Калитки`.

## B — клиентские эффекты, знаки, lang и client-тесты

Worktree: `/Users/aleksandr/claude code rus/Veldar-agent-worktrees/0.3.7-wicket-client`; ветка `feature/0.3.7-wicket-client`.

Владеет только:

- `src/main/resources/assets/veldar/lang/en_us.json`;
- `src/main/resources/assets/veldar/lang/ru_ru.json`;
- `src/main/resources/assets/veldar/textures/gui/sprites/sign/wicket.png` (новый);
- `src/main/resources/assets/veldar/textures/gui/sprites/sign/otsvet.png` (новый);
- `src/gametest/java/dev/veldar/test/VeldarClientGameTest.java`;
- при необходимости новые client-only файлы под `src/client/java/dev/veldar/client/`, но без новой сетевой модели и HUD.

Не меняет server mechanic, mixins, `Veldar.java`, power JSON, server-tests, общие test utilities, `fabric.mod.json`, `ROADMAP`, `NEXT`, `gradle.properties`. Не просматривает PNG через модель; проверяет только наличие и размер/декодирование инструментами. Коммит `0.3.7: знаки и эффекты Калитки`.

## Интеграция и проверка

1. Merge A, затем B в `feature/0.3.7-wicket`; пересечений по tracked files быть не должно.
2. Оркестратор запускает `compileJava`, `compileClientJava`, `compileGametestJava`, `processResources`, `processGametestResources`, полный server `runGameTest` и полный client `runClientGameTest`; PNG не загружать в модель.
3. `git diff --check`, поиск незарегистрированных handlers/TODO, `git diff --stat`, `git status`.
4. Свежий high-reasoning ревьюер проверяет интегрированный diff, игровые правила и тесты. Исправления поручаются только A или B в их границах; оркестратор игровой код не пишет.
5. После зелёных проверок — итоговый коммит при необходимости, без push/tag/release. Интегратору версии и roadmap не менять.
