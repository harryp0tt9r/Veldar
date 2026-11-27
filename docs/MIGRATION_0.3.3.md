# Миграция 0.3.2 → 0.3.3: Малое Горнило I

## Итоговый вердикт

`0.3.3` — **обратно совместимое чтение миров 0.3.2 с намеренным разрывом сетевой совместимости по версии релиза**. Существующие записи мастеров, `ArtifactData`, `MasterViewPayload`, handshake и upgrade-данные не меняются. Добавляются только новые блоки `veldar:crucible` и `veldar:pedestal`, их block entity, рецепт Горнила и ресурсы. Офлайн-конвертер и проход по старым NBT не нужны: в мире 0.3.2 ещё нет новых block entity.

Откат после появления новых блоков в сохранении не поддерживается: код 0.3.2 не знает их registry id и не сможет восстановить содержимое. До обновления обязателен backup всего мира; проверка выполняется на копии. Единственный гарантированный откат — восстановление полного backup, а не запуск нового сохранения старым jar.

Источники границ: [PLAN.md](../PLAN.md), [ROADMAP 0.3.3–0.3.4](ROADMAP.md), [правила Горнила](GORNILO_UPGRADE.md), [технические заметки](dev/GORNILO_UPGRADE.md) и принятая [миграция 0.3.2](MIGRATION_0.3.2.md). Проверен фактический diff `bef91ec..3f9ccbc`: в нём изменены `MasterEntry`, `MasterRegistry`, `MasterService`, upgrade/power API и тесты, но нет блоков, block entity или ресурсов Горнила. Неизменённые форматы повторно не мигрируются.

## 1. Breaking changes и границы Java API

- Старые миры, команды, datapack и Java-вызовы 0.3.2 должны продолжать работать без изменения аргументов и результатов. Новые `dev.veldar.crucible.*` классы — добавление API, а не замена `MasterService.promote`, `MasterEntry`, `ArtifactData` или сетевых records.
- В `VeldarBlocks`, `VeldarItems`, `VeldarCreativeTab`, `Veldar` и `VeldarClient` допустимы только новые регистрации и вызовы инициализации. Точки входа уже находятся в [`Veldar.onInitialize`](../src/main/java/dev/veldar/Veldar.java) и [`VeldarClient.onInitializeClient`](../src/client/java/dev/veldar/client/VeldarClient.java).
- Не менять существующие конструкторы/copy-методы `MasterEntry`, сигнатуры `PowerDef`/`PowerGrant` и бинарные codec существующих payload. В diff 0.3.2 специально сохранены прежние Java-конструкторы; 0.3.3 не должен отменять это решение.
- Вещь на Горниле — только хранимый и отображаемый stack. Помещение, изъятие, лучи и заполненные пьедесталы **не вызывают** `promote`, не меняют `stage`, `peak`, `tuning`, revision, эфир или содержимое стаков. Ритуальная фаза, claims, nonce, escrow, скрытие предметов и атомарный commit не создаются.
- Единственный ожидаемый multiplayer breaking change — версия `0.3.3`: смешанные клиент/сервер 0.3.2/0.3.3 отклоняются существующим `VersionCheck`. Это не повод добавлять protocol version или ослаблять handshake.

## 2. Persistent-состояние и codecs

### Общий контракт

Оба block entity хранятся вместе с чанком через штатные `loadAdditional`/`saveAdditional`, а не через новый глобальный `SavedData`. Пустой слот — `ItemStack.EMPTY`, никогда не `null`. Для чтения/записи stack использовать registry-aware `NbtOps` и API `ItemStack`, подтверждённые SPIKE на 26.3; не дублировать вручную item id/components.

| Владелец данных | Persistent NBT | Defaults |
|---|---|---|
| `PedestalBlockEntity` | один `ItemStack` под стабильным ключом `item` | отсутствующий ключ = пустой слот |
| `CrucibleBlockEntity` | один `ItemStack` под `item`; личные запасы под `stocks` | отсутствующие `item`/`stocks` = пустой слот/пустой список |

`stocks` — детерминированный **список**, а не зависящий от порядка `HashMap` объект. Каждая запись содержит UUID игрока и его предметы/осколки как список полных `ItemStack`; технический ключ списка предметов — `items`. Не вводить enum будущих видов осколков и не заменять полный stack числом: в 0.3.3 отсутствуют отдельные shard items и правила их обрядового списания. На одного UUID — не более одной записи; внутри записи stacks сохраняют свой порядок слотов. Записи перед encode сортируются по канонической строке UUID, пустые записи не создаются. Decode объединять записи одного UUID запрещено: дубликат считается повреждением.

Codec/decoder должен требовать корректные UUID, неотрицательные и допустимые `ItemStack` и отклонять неизвестную структуру записи вместо тихой подмены пустым состоянием. Ошибка битого centre/pedestal stack или одной stock-записи логируется с dimension/pos и делает загрузку block entity неуспешной; **нельзя молча сохранить поверх исходника очищенные данные**. Отсутствующие необязательные контейнеры — единственный нормальный default. Не применять здесь частичное отбрасывание записей `MasterRegistry`: потеря одного личного запаса недопустима.

Round-trip обязан быть детерминированным: `decode(encode(state)) == state`, повторный encode даёт равный NBT, UUID и порядок items не меняются, components/stack count сохраняются. Личные запасы принадлежат конкретному Горнилу и конкретному UUID; никакого общего серверного пула или связывания по никнейму. Имя игрока в NBT не нужно.

### Изменения и грязное состояние

Каждое реальное изменение слота или запаса на server thread вызывает `setChanged()`. Повторный отказ/no-op не очищает и не перезаписывает данные. Изменение видимого слота дополнительно вызывает `level.sendBlockUpdated(pos, oldState, newState, Block.UPDATE_ALL)` (или подтверждённый SPIKE эквивалент с тем же уведомлением клиентов). Личные запасы изменяются и сохраняются без рассылки их содержимого клиентам.

## 3. Старый мир, выгрузка, разрушение и откат

1. При первом запуске мира 0.3.2 все прежние block entity, `veldar:masters`, эфир, предметы и upgrade JSON читаются прежним кодом. Новые Горнило и пьедесталы появляются только после крафта/выдачи/установки; автоматического сканирования и преобразования мира нет.
2. При обычном сохранении и выгрузке чанка centre item, pedestal item и все stocks должны попасть в chunk NBT. При повторной загрузке восстанавливается то же состояние; никакие chunks не force-load для layout или хранения.
3. Фиксированный layout — только N/E/S/W, тот же Y, дистанции 2–4; на стороне выбирается ближайший пьедестал. Чтения ограничены этими 12 позициями и защищены проверкой загруженности, без box scan и `getChunk` ради загрузки. Это чтение не изменяет NBT и не является началом обряда.
4. При разрешённом разрушении существует один путь выдачи содержимого: block item через loot, centre/pedestal stacks и stocks через единый custom-drop путь. Vanilla loot не должен повторно выдавать содержимое. Каждый stack выпадает ровно один раз, включая creative/выключенные block drops согласно общему drop-контракту реализации; защищённый выброс связывается с владельцем через `ItemEntity.setTarget(owner)` только в подтверждённом SPIKE объёме.
5. Горнило с настоящей вещью ломают владелец или admin; пустое Горнило и пьедестал вне обряда доступны обычному разрушению. Проверка admin использует существующий `VeldarPermissions.isAdmin`. Двойник, чужая и пустая запись не дают прав владельца.
6. `PlayerBlockBreakEvents.BEFORE` регистрируется в существующей фазе `veldar:gate`, уже упорядоченной до `Event.DEFAULT_PHASE` в [`HearthService`](../src/main/java/dev/veldar/hearth/HearthService.java). Повторная `addPhaseOrdering` безопасна только при той же паре фаз; слушатель пропускает остальные блоки и не меняет старые listeners. В 0.3.3 нет дополнительной блокировки «занято обрядом».
7. Backup делается до обновления. После установки новых блоков откат возможен только восстановлением копии всего мира; удаление jar/файлов вручную или замена новых id на воздух не считается миграцией.

## 4. Сеть и клиент/сервер

- **Новых custom payload нет.** Не менять [`VeldarNetworking`](../src/main/java/dev/veldar/net/VeldarNetworking.java), `MasterViewPayload`, `PowerTablePayload`, stream codecs и порядок регистрации.
- Видимые stacks синхронизируются стандартным block-entity update packet: `getUpdateTag()` содержит только `item`, `getUpdatePacket()` использует vanilla packet этого block entity. Persistent `stocks` в update tag не попадают. Клиентский `loadAdditional` читает только разрешённую display-проекцию.
- При первом входе/загрузке чанка vanilla посылает начальный block-entity tag; после ручного изменения сервер рассылает обновление через `sendBlockUpdated`. Повторные клики выполняются на server thread, клиент не предсказывает права и не является источником истины.
- Лучи — только `ServerLevel.sendParticles` по явному безопасному серверному триггеру от заполненных пьедесталов к Горнилу. Ни скрытия, ни перемещения, ни расхода ItemStack, ни ритуального состояния; отдельного client network protocol нет.
- Title/subtitle относятся только к SPIKE: проверить реальные конструкторы vanilla `ClientboundSetTitleTextPacket`/subtitle и серверную отправку. В 0.3.3 они не запускают повышение ступени и не требуют новых payload.
- [`VersionCheck`](../src/main/java/dev/veldar/net/VersionCheck.java) остаётся неизменным: точный `equals`, отказ клиенту без мода/канала или с другой версией. После DOC-шага обе стороны обязаны быть `0.3.3`; прежние `VersionGameTest` сохраняются.

## 5. Регистрация и render state

- `veldar:crucible` и `veldar:pedestal` регистрируются как block + block item + block entity type с корректным набором поддерживаемых блоков. Использовать `ResourceKey`, `Properties.setId` и `BuiltInRegistries`, как в [`VeldarBlocks`](../src/main/java/dev/veldar/item/VeldarBlocks.java) и [`VeldarItems`](../src/main/java/dev/veldar/item/VeldarItems.java); оба block items добавляются в существующую creative tab.
- Оба блока `PushReaction.IMMOVEABLE`, имеют blockstate/model/item model, обе локализации и self-loot. Пьедестал не реализует `Container`, `WorldlyContainer` или Fabric `Storage`; Горнило тоже не открывает автоматизации.
- Renderer регистрируется только в client source set через `BlockEntityRenderers.register` в `VeldarClient`. Реализация следует доказанному шаблону [`ObeliskRenderer`](../src/client/java/dev/veldar/grave/ObeliskRenderer.java): собственный `BlockEntityRenderState`, `createRenderState()`, затем `extractRenderState(...)` с `BlockEntityRenderState.extractBase(...)`.
- В `extractRenderState` копировать только видимый centre/pedestal `ItemStack` и необходимые координаты/состояние; не удерживать block entity/level и не вычислять владельца, layout, личные запасы или правила на клиенте. `submit(...)` использует актуальный item-model submit API, подтверждённый SPIKE; пустой stack ничего не рисует. Particle beams остаются server-driven.

## 6. Recipe, loot, datapack и `/reload`

- Добавляется ровно один временный shapeless recipe `data/veldar/recipe/crucible.json`: пять ingredients — четыре отдельных `minecraft:iron_ingot` и один `minecraft:blast_furnace`, результат `veldar:crucible`. Не заменять четыре слитка одним ingredient с count 4, если API shapeless этого не поддерживает. Рецепт пьедестала не создаётся.
- `data/veldar/loot_table/blocks/{crucible,pedestal}.json` выдают только соответствующий block item, по образцу [`last_hearth.json`](../src/main/resources/data/veldar/loot_table/blocks/last_hearth.json). Содержимое не дублируется в loot.
- Vanilla recipe/loot reload достаточен; новый reload listener не нужен. [`UpgradeLoader`](../src/main/java/dev/veldar/upgrade/UpgradeLoader.java) продолжает обслуживать только `data/<namespace>/upgrade/**/*.json`; временный recipe туда не добавляется.
- `/reload` меняет доступность recipe/loot для последующих операций, но не создаёт/удаляет поставленные блоки и не трогает их NBT, stocks, записи мастеров или revision. Битый recipe datapack обрабатывается vanilla с ошибкой данных; мод не должен молча подменять его другим балансом.
- Datapack 0.3.2 без новых ресурсов остаётся валидным. Синтетические recipe/структуры тестов живут только под `veldar-test` и не меняют штатный баланс.

## 7. Обязательные автоматические проверки

Все новые классы тестов регистрируются задачей TEST; старые тесты и утверждения не ослабляются. Живой плейтест не заменяет эти сценарии.

1. **NBT:** отсутствующие поля/defaults, пустые и непустые stacks с components, два и более UUID, сортировка stocks, два последовательных encode, decode → encode → decode. Битый UUID, дубликат UUID, неверный stack/count/type дают явную ошибку без очистки и перезаписи соседних данных.
2. **Старый мир:** копия реального сохранения 0.3.2 открывается на 0.3.3; контрольные `MasterEntry` (включая `peak`/`tuning` и неизвестные id), `ArtifactData`, инвентарь и upgrade-результат равны до любого взаимодействия с Горнилом. После повторного сохранения старые данные не меняют смысл.
3. **Настоящее сохранение:** установить centre/pedestal stacks и запасы двух UUID, сохранить чанк, выгрузить/загрузить его и получить новые block entity objects; сравнить всё содержимое. Отдельный restart-модельный тест читает сохранение без старых ссылок. Не ограничиваться `TestUtil.nbtRoundTrip`.
4. **Действия и права:** владелец кладёт/забирает настоящую вещь; чужой, allowed-но-не-owner, двойник и пустая запись не обходят запрет. Пьедестал принимает/отдаёт stack только рукой. Повторный и одновременный double-click, полный/пустой слот, разрушение и повторный break не создают потерь/дублей; сумма предметов до/после сохраняется.
5. **Запасы:** UUID A никогда не читает/не изменяет запас UUID B; запасы переживают restart-модель и chunk unload; automation/hopper/dispenser не имеют доступа. При разрушении centre item и каждый личный запас выпадают ровно один раз, с корректным target по результатам SPIKE.
6. **Layout и лучи:** N/E/S/W, дистанции 1/2/3/4/5, разный Y, ближайший из двух на стороне, chunk boundary без принудительной загрузки. Лучи запускаются от заполненных пьедесталов; NBT и counts после эффекта побитово равны исходным, `stage`/`peak`/`tuning`/revision/эфир не меняются.
7. **Сеть:** реальные подключённые клиенты получают начальный tag и update после каждого видимого изменения; centre/pedestal stacks совпадают после encode/decode. В packet/update tag отсутствуют stocks других игроков. Два клиентских входа завершаются без unknown payload/network errors; смешанные версии по-прежнему отклоняются неизменным `VersionCheck`.
8. **Renderer:** реальный stack проходит `extractRenderState`, render state не ссылается на block entity, кадр содержит вещь и лучи; пустой слот безопасен. Проверяются только новые PNG.
9. **Recipe/loot/reload:** shapeless принимает ровно требуемые пять ingredients и выдаёт Горнило; отсутствие/лишний ingredient не создаёт обход. Self-loot и custom contents не дублируются. До/после `/reload` поставленные block entity и stocks равны; новый recipe виден после reload, ошибки datapack не роняют сервер.
10. **Регрессия:** прежние registry, version, power/upgrade, commands и protection game-tests остаются зелёными. Финальные `./gradlew clean build` и `./gradlew runClientGameTest` выполняются на интеграции по PLAN.

## 8. Риск перед 0.3.4

Незакоммиченный аудит `BALANCE_AUDIT_BEF91EC` и фактический [`ManaRules`](../src/main/java/dev/veldar/mana/ManaRules.java) подтверждают: резерв равен `10 + items + growth`, items ограничены 9, текущее Пробуждение даёт 8; естественный максимум **27**, а ворота 0.3.4 требуют **30**. Значит будущий нормальный подъём на ступень 2 пока недостижим. Лагеря и якорь отнесены ROADMAP к 0.3.6, после обряда 0.3.4.

Это фиксируемый риск планирования, **не задача 0.3.3**: не реализовывать лагеря/якорь, не добавлять `+8`, не снижать ворота и не менять баланс. В 0.3.3 вещь на Горниле остаётся заглушкой; успешные persistence/render/network тесты не должны заявляться как работающий обряд или достигнутая ступень 2.
