# NEXT — 0.3.5 «Холод и Второе дыхание»

Версия мода — `0.3.5`; итоговый артефакт — `build/libs/veldar-0.3.5.jar`. Контракт реализации и миграции: `PLAN.md` и `docs/MIGRATION_0.3.5.md`.

## Фактический объём

- Серверный `ManaRules` выводит зону из текущего эфира: тепло от 30% резерва, озноб ниже 30%, стынь ниже 10%, пустота ниже 1,00. Границы 30%, 10% и 1,00 принадлежат более тёплой зоне. `ChillService` применяет transient modifiers движения, скорости атаки и копания и добавляет exhaustion раз в секунду; сила штрафов `k = clamp((резерв - 15) / 35, 0, 1)`. При резерве до 15, в creative/spectator и под теплом штрафы и запрет платных сил выключены, зона остаётся видимой. В неподавленной пустоте платные силы отказывают до списания и cooldown.
- «Ложе греет» на 1200 тиков после respawn и успешного обряда ступени отключает только штрафы, exhaustion и запрет платных сил; зона и визуальный холод сохраняются. Warm deadline и runtime-зона не сохраняются.
- Второе дыхание открыто при резерве от 60 и даёт ×1,2 к восстановлению строго ниже 90% флакона. Оно не перемножается с местами: применяется большее из Очага ×3 и ×1,2. Порог, множитель и граница наполнения читаются из необязательных `second_wind.threshold`, `second_wind.mult`, `second_wind.fill_below`. При повторном открытии после закрытия сообщение отправляется снова, без дублей на каждом пересчёте.
- Существующий `ManaPayload` использует `zone` 0–3 и флаги тепла и Второго дыхания без изменения wire-формы. `/veldar mana stats` показывает секунды озноба, стыни и пустоты и их долю боевого времени за текущий server run. Знак холода занимает первое место общего `SignRow`, предел остаётся шесть, последний знак мастера вытесняется.
- `ChillOverlay` — тонкий renderer поверх vanilla `minecraft:textures/misc/powder_snow_outline.png`: отдельный HUD element после `VanillaHudElements.MISC_OVERLAYS` выполняет полноэкранный `GuiGraphicsExtractor.blit` с `RenderPipelines.GUI_TEXTURED` и `ARGB.white(alpha)`. Alpha зависит только от зоны и резерва из `ManaPayload`; пустота пульсирует за 60 тиков, выдох `PLAYER_BREATH` звучит с периодами 160/100/60 тиков. `ticksFrozen`, урон, powder snow и leather armor наш холод не меняет; vanilla freezing остаётся независимым и может накладываться визуально.
- Существующий `ManaHud` рисует иней, ледяное стекло, тёмную крышку пустоты и золотую искру Второго дыхания. Собственная frost-текстура, MobEffect и отдельная сеть не добавлены.

## Миграция и границы

Мир 0.3.4 открывается без офлайн-конвертера и изменения persistent-форматов: `ManaState`, `ManaGrowth`, схемы артефактов и записи Горнила не меняются. Клиент и сервер должны обновиться до 0.3.5 вместе из-за точного `VersionCheck`; откат после запуска — только восстановлением полного backup. Эфир сохраняется, тепло, modifiers, client visuals и server-run статистика transient.

Автоматически проверены codec, relog и отсутствие persistence у transient-состояния. Реальная копия полного мира 0.3.4 и физический restart не проверялись. Живая игра с друзьями не проводилась; плотность лагерей и читаемость изображений человеком не подтверждены. Призыв, вторые ACTIVE-эффекты, ступень 3, Сверка, неустойчивость, Вставшие и содержимое 0.3.6+ не входят в этот шаг.

Известный minor: статический счётчик `ChillOverlay.ticks` не сбрасывается на disconnect, поэтому фаза пульсации пустоты и расписание выдоха переносятся между подключениями. Серверные зона, штрафы и тепло от этого не зависят.

## Проверки

Для итогового дерева зафиксированы автоматические проверки:

- `git diff --check` — успешно.
- `./gradlew clean build` — **BUILD SUCCESSFUL**; server JUnit: **1026 tests, 0 failures**.
- `./gradlew runClientGameTest` — **BUILD SUCCESSFUL**.
- Создан `build/libs/veldar-0.3.5.jar`.
- Client game-test создал и автоматически проверил наличие **9 PNG** с числовыми префиксами: warm, chill, frost, void, day, night, bed-warm, cold + 6 signs + flask и отдельный vanilla powder snow. Из-за HTTP 400 PNG не просмотрены; визуальная читаемость не заявляется проверенной.

Ручные галочки `docs/CHECKLIST.md` не отмечены.

## SPIKE 0.3.5 — vanilla powder-snow/frost overlay (Minecraft 26.3)

Проверены именно mapped/deobf JAR текущего `minecraft_version=26.3`: `minecraft-clientonly-deobf-26.3.jar` и `minecraft-common-deobf-26.3.jar` из Fabric Loom cache. Сигнатуры и тела ниже подтверждены `javap -p -c`, а не названиями из предыдущих версий.

### Доказанные API и поток vanilla

- Фактический renderer находится в `net.minecraft.client.gui.Hud`, не в старом `Gui` и не в `ScreenEffectRenderer`. Приватный метод `Hud.extractCameraOverlays(GuiGraphicsExtractor, DeltaTracker)` проверяет `LocalPlayer.getTicksFrozen() > 0`, затем вызывает `extractTextureOverlay(graphics, POWDER_SNOW_OUTLINE_LOCATION, player.getPercentFrozen())`.
- `Hud.POWDER_SNOW_OUTLINE_LOCATION` — приватный static `Identifier`, инициализированный как `Identifier.withDefaultNamespace("textures/misc/powder_snow_outline.png")`. Файл `assets/minecraft/textures/misc/powder_snow_outline.png` действительно присутствует в client JAR.
- Общий метод `Hud.extractTextureOverlay(GuiGraphicsExtractor, Identifier, float)` **private**. Его тело превращает float в цвет через `ARGB.white(float)` и вызывает `GuiGraphicsExtractor.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0F, 0F, guiWidth(), guiHeight(), guiWidth(), guiHeight(), color)`. Отдельного public vanilla-метода «render frost с произвольным alpha» нет; без mixin/invoker готовый приватный метод вызвать нельзя.
- Нужная тонкая операция доступна публично: `GuiGraphicsExtractor.blit(RenderPipeline, Identifier, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight, int color)`. `RenderPipelines.GUI_TEXTURED` public static; `Identifier.withDefaultNamespace(String)` и `ARGB.white(float)` public static. Vanilla alpha здесь — именно ARGB color последним аргументом `blit`.
- `Entity.getPercentFrozen()` public и возвращает `min(getTicksFrozen(), getTicksRequiredToFreeze()) / (float)getTicksRequiredToFreeze()`. Поэтому использовать его для нашего процента нельзя без изменения freezing state. `Entity.setTicksFrozen(int)`, `getTicksFrozen()` и `clearFreeze()` в нашем пути не вызываются вообще.
- Точка подключения уже используемого Fabric API подтверждена: `HudElementRegistry.attachElementAfter(Identifier, Identifier, HudElement)`; `VanillaHudElements.MISC_OVERLAYS` существует. Существующий `ManaHud` также доказывает совместимость сигнатуры `HudElement`: `extract(GuiGraphicsExtractor, DeltaTracker)`.

### Выбранный путь

Выбран **тонкий `ChillOverlay` поверх vanilla texture**, без собственной текстуры и без invoker в приватный `Hud`: зарегистрировать отдельный HUD element около `VanillaHudElements.MISC_OVERLAYS`, взять `minecraft:textures/misc/powder_snow_outline.png` через `Identifier.withDefaultNamespace`, ограничить наш alpha диапазоном `0..1` (`ARGB.white(alpha)`) и выполнить ровно тот же полноэкранный `blit`, что и `Hud.extractTextureOverlay`. Процент/alpha приходит только из нашего клиентского состояния `ManaPayload`; `getPercentFrozen()` не подменяется и не используется.

Vanilla frost остаётся отдельным вызовом vanilla `Hud`: наш renderer ничего не пишет в `LocalPlayer`, `Entity`, server state или блоки. Следовательно, он не меняет `ticksFrozen`, не запускает freezing damage, не создаёт/изменяет powder snow и не влияет на leather armor. При одновременном vanilla freezing оба независимых overlay могут быть видны; тест CLIENT обязан проверить этот случай отдельно.

### Sounds/effects

- Безопасный локальный one-shot: `LocalPlayer.playSound(SoundEvent, float volume, float pitch)`; bytecode показывает только `Level.playLocalSound(..., false)`. Для выдоха существует `SoundEvents.PLAYER_BREATH` с id `entity.player.breath`. Использовать редко, только на доказанном переходе/по MANA_CORE, без проигрывания каждый кадр.
- Не использовать `PLAYER_HURT_FREEZE`: это звук урона и ложно сообщает о freezing damage. `POWDER_SNOW_STEP/FALL/BREAK/PLACE/HIT` тоже не подходят для маны: они обозначают взаимодействие с рыхлым снегом.
- MobEffect, freezing ticks, block particles и powder-snow fog для нашего холода не добавлять: overlay уже даёт требуемый эффект без серверных побочных состояний.

Проверка документации: `git diff --check -- NEXT.md`.
