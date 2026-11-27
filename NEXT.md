# NEXT — 0.3.4 «Малое Горнило II»

Версия мода - `0.3.4`; итоговый артефакт - `veldar-0.3.4.jar`. Контракт реализации и миграции: `PLAN.md` и `docs/MIGRATION_0.3.4.md`.

## Фактический объём

- Десять ясных `_stage_2` ritual JSON: резерв 30, плата `max(3, ceil(0,35R))`, `shards_enabled=false`, фиксированные N/E/S/W, железо и гнилая плоть вместо будущих веладия и Золы. Полная таблица валидируется и публикуется атомарно.
- Обряд около 160 тиков переиспользует centre slot, пьедесталы и stocks. Transient state/claims не сохраняются; предметы остаются на месте до одного nonce-guarded commit, точные shrink и списание строго P не допускают частичного commit. После unload/restart обряд неактивен и предметы видимы.
- До трёх допущенных присевших помощников в радиусе 4 делят плату по `floor(P/N)` с остатком по одному. Реализованы бесплатные отмены, платные срывы и очистка claims при любом исходе.
- Успех даёт stage 2, +8 резерва с пустой новой глубиной, pinned Зарубку и title «Узнала руку», тексты второй силы, будущего Призыва через `Component.keybind("key.veldar.recall")` и 60-секундного контракта без штрафов холода.
- Лагеря +3 (максимум четыре разных `#minecraft:abandoned_camp`) и якорь +5 перенесены из 0.3.6, persistent и идемпотентны. На каждом тире памяти есть одиночный маршрут к резерву 30; плотность лагерей в реальных мирах не проверена.
- Development `/veldar-dev crucible state|abort|seed`: фаза/claims/abort flags, бесплатная отмена и только событийный seed. Новые тексты используют префикс `veldar.crucible.*`; строки отказа не длиннее 55 знаков.

## Границы

Вторая сила только разблокирована существующим data-driven каркасом; её ACTIVE-эффект не реализован. Призыв, регистрация его keybind и возврат вещи, холод, ступень 3, Сверка, неустойчивость, Вставшие и осколки в цене не реализованы. Сообщения о будущем Призыве и 60 секундах не заявляют эти механики готовыми.

Мир 0.3.3 открывается без офлайн-конвертера, но клиент и сервер должны обновиться вместе. После записи новых данных откат - только полный backup.

## Проверки

Для текущего дерева зафиксированы автоматические проверки:

- `git diff --check` — успешно.
- `./gradlew clean build` — **BUILD SUCCESSFUL**; server JUnit: **1009 tests, 0 failures**.
- `./gradlew runClientGameTest` — **BUILD SUCCESSFUL**.
- Собран `build/libs/veldar-0.3.4.jar`, размер **1162482 bytes**.
- Просмотрены только новые PNG, созданные client game-tests.

Живая игра с друзьями не проводилась, ручные галочки `docs/CHECKLIST.md` не отмечены. Отдельного будущего шага 0.3.6 для лагерей и якоря нет.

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
