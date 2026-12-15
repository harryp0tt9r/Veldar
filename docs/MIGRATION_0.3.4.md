# Миграция 0.3.3 → 0.3.4: Малое Горнило II

## Итоговый вердикт

`0.3.4` читает миры `0.3.3` без офлайн-конвертера. Существующие `ArtifactData`, `ArtifactSchema.CURRENT`, `MasterRegistry.FORMAT`, записи мастеров, centre slot, пьедесталы и личные stocks сохраняют формат и смысл. Новые persistent-данные — только необязательные поля источников резерва с defaults; состояние незавершённого обряда не сохраняется вообще.

Multiplayer остаётся намеренно несовместим между разными версиями: существующий [`VersionCheck`](../src/main/java/dev/veldar/net/VersionCheck.java) требует точного совпадения версии, поэтому клиент и сервер обновляются до `0.3.4` вместе. Откат после сохранения новых данных возможен только восстановлением полного backup мира.

Контракт основан на `PLAN.md`, разделе `MIGRATE-0.3.4`, фактическом diff `bef91ec..db25c4f` и принятых миграциях [0.3.2](MIGRATION_0.3.2.md) и [0.3.3](MIGRATION_0.3.3.md). Повторно неизменённые форматы не пересматриваются.

## 1. Breaking changes и границы

- Игровое поведение меняется аддитивно: обряд ступени 2, лагеря и якорь. Пустой ПКМ по заполненному Горнилу теперь запускает обряд вместо попытки забрать вещь; Shift+ПКМ во время лучей отменяет его, вне обряда сохраняет старый просмотр лучей.
- Java API `MasterService.promote` остаётся общим путём повышения. Существующие `MasterViewPayload`, `PowerTablePayload`, их stream codecs и регистрация payload не меняются. Ritual table — серверные данные, отдельный клиентский пакет не нужен.
- Вторая сила разблокируется уже существующими stage additions через [`Upgrades`](../src/main/java/dev/veldar/upgrade/Upgrades.java), `UpgradeTable` и `LoadoutService`. Реальный ACTIVE-эффект второй силы, Призыв, холод, ступень 3, Сверка, неустойчивость и осколки в цене не входят в `0.3.4`; сообщения о них не означают их реализацию.
- `shards_enabled=false` обязателен во всех встроенных `_stage_2.json`. Старые stocks не расходуются и не получают новый формат. Снятие `shards_enabled` и старые `item`/`stocks` в block entity не меняются.
- Не добавлять `Container`, `WorldlyContainer`, Fabric Storage, item-handler, новый escrow/refund/resume API или второй путь хранения содержимого Горнила.

## 2. Переход 0.3.3 → 0.3.4

1. Остановить сервер и сделать копию всего мира. Обновить мод на клиенте и сервере; datapack с ресурсами `0.3.3` остаётся валидным.
2. При первом запуске не сканировать мир и не переписывать NBT. Прежние centre/pedestal stacks и UUID-keyed stocks читаются текущими codecs; отсутствующие поля `ManaGrowth` получают defaults.
3. Новые JSON публикуются при загрузке datapack. Обряд доступен только для опубликованной полной таблицы десяти мастеров; ошибка данных не должна превращаться в бесплатное или частичное повышение.
4. До первого успешного обряда старые миры не получают ни резерв, ни ступени автоматически. Лагерь/якорь начисляются один раз при выполнении соответствующего игрового условия, а не массовой ретроспективной раздачей.
5. `gradle.properties` поднимается до `0.3.4`; смешанные `0.3.3`/`0.3.4` соединения отклоняются.

## 3. Лагеря, якорь и идемпотентность резерва

### Persistent-форма

[`ManaGrowth`](../src/main/java/dev/veldar/data/ManaGrowth.java) уже сохраняется и копируется при смерти через [`VeldarAttachments.MANA_GROWTH`](../src/main/java/dev/veldar/data/VeldarAttachments.java). Расширить его обратно совместимо:

- `camps`: необязательный детерминированно отсортированный набор удостоверений посещённых structure starts, default `[]`;
- `anchor`: необязательный boolean, default `false`.

Один лагерь нельзя представлять только structure id: разные старты одной и той же структуры должны считаться разными. Удостоверение содержит dimension и стабильную позицию structure start (минимум chunk/pos старта), а не ник игрока и не текущую координату костра. Набор ограничен четырьмя разными удостоверениями; пятый не даёт резерв и не перезаписывает прежние. Не хранить одно только число посещений — оно не позволяет отличить повтор от нового лагеря.

Старые четыре rite flags и правила `has`/`counts`/`with`/`flag` сохраняются. Все copy-конструкторы переносят новые поля. Codec обязан читать NBT `0.3.3` без `camps`/`anchor`, сохранять порядок при повторном encode и не создавать dirty при повторном событии. Повышать `ArtifactSchema.CURRENT` или `MasterRegistry.FORMAT` для player attachment не требуется.

### Учёт и общий API источников

[`ManaRules.growth`](../src/main/java/dev/veldar/mana/ManaRules.java) суммирует прежние `EtherRites.gain(order)`, `3 × camps.size()` (не более 12), `5` за anchor и вклад успешного обряда. Задача B должна предоставить в `dev.veldar.mana.reserve` общий типизированный API источников, а задача D — зарегистрировать через него вклад `+8` ступени 2; запрещено обходить `ManaRules` отдельным изменением HUD или `ManaState`.

Идемпотентные операции возвращают `UNCHANGED`, не вызывают повторную награду и не меняют attachment. После реального изменения вызывается [`ManaService.reserveChanged`](../src/main/java/dev/veldar/mana/ManaService.java): он обновляет лимит и клиент, не наполняя добавленную глубину. Смерть сохраняет camps/anchor и уже заработанный `+8`.

Формула до повышения:

`R = min(100, 18 + 3t + 3c + 5a)`, где `t=0..3`, `c=0..4`, `a=0/1`.

Матрица обязана доказать одиночный маршрут `R≥30` для каждого тира: `(t,c)` без якоря — `(0,4)`, `(1,3)`, `(2,2)`, `(3,1)`; с якорем — соответственно 3/2/1/0 лагерей. Прежний максимум 27 не является новым потолком. Плотность `#minecraft:abandoned_camp` в реальных мирах не доказана и остаётся риском доступности.

## 4. Переиспользование centre slot, пьедесталов и stocks

Источники истины остаются фактическими классами `0.3.3`:

- [`CrucibleBlockEntity`](../src/main/java/dev/veldar/crucible/CrucibleBlockEntity.java): `getItem`, `isGenuineOwner`, `placeItem`, `takeItem`, `getStock`/`setStock`, `pedestals`;
- [`PedestalBlockEntity`](../src/main/java/dev/veldar/crucible/PedestalBlockEntity.java): один stack под `item`;
- [`CrucibleService`](../src/main/java/dev/veldar/crucible/CrucibleService.java): существующий break gate и единственный contents-drop путь.

Перед стартом snapshot фиксирует master id, instance UUID, owner UUID, stage=1, revision и count=1 centre stack. `isMasterOwner` сверяет код мастера и владельца с `MasterRegistry`. Чужая и невыданная вещи, а также допущенный не-владелец не проходят. UUID стопки проверяется при продолжении обряда. Смена owner/instance/revision/stage или исчезновение centre stack — бесплатная отмена.

[`CrucibleBlockEntity.pedestals`](../src/main/java/dev/veldar/crucible/CrucibleBlockEntity.java) остаётся единственным layout: N/E/S/W, один Y, дистанции 2–4, ближайший пьедестал на стороне, только загруженные чанки. Роли фиксированы: N — Дар, E — Сплав, S — Память, W — Рука. Старт и повторные проверки используют те же позиции; лишний дальний пьедестал не участвует.

До commit предметы физически остаются в centre/pedestal slots. Claims запрещают ручное изменение используемых slots, но не превращают их в инвентарь обряда. Persistent `stocks` и их NBT `player`/`items` не меняются: при `shards_enabled=false` нет ни проверки, ни списания stock. Если позднее осколки включены, расход идёт только через `getStock`/`setStock` конкретного UUID, без новой карты запасов.

Потребление выполняется точным `shrink(required)` либо эквивалентным setter: излишек остаётся, пустой результат — `ItemStack.EMPTY`, каждое реальное изменение вызывает `setChanged()` и видимое block update. `drainContents`/`drainItem` используются только при разрушении, не для оплаты.

## 5. Transient rite: без сохранения, resume и escrow

Новый `dev.veldar.rite.crucible` держит runtime state в памяти сервера: dimension/pos Горнила, nonce, фазу и tick counter, snapshots, payer UUID, claims и abort flags. Он не входит в `saveAdditional`, `loadAdditional`, `ManaGrowth`, `MasterEntry` или отдельный `SavedData`.

- Старт, тики, commit и обе формы отмены выполняются только на server thread. Продолжительность — около 160 block-entity ticks, не wall clock; чанки не force-load.
- Claims centre и всех используемых пьедесталов захватываются атомарно «все или ничего». Ключ общего пьедестала — `(dimension, BlockPos)`; значение содержит Горнило и nonce. При занятости ничего не стартует.
- Claims и transient links освобождаются при success, free abort, платном срыве, `setRemoved`, chunk unload, server stop и повторном завершённом nonce. Статические damage/death/disconnect listeners только ставят flags; tick исполняет исход.
- Разрешённый `hidden` — исключительно display-проекция в vanilla update tag. Он не удаляет и не обнуляет реальный stack и никогда не пишется в persistent NBT. При загрузке block entity не существует фазы или hidden state.
- **После unload/restart незавершённый ритуал всегда неактивен. Resume нет, escrow нет, возвратов нет: предметы не скрыты, centre/offerings/stocks находятся там же с теми же counts.**
- Отмена не создаёт ItemEntity. Разрушение использует прежний единственный drop путь, чтобы не дублировать содержимое.

Бесплатные исходы: PvP-удар, разрушение/нарушение структуры, подмена вещи/владельца, Shift+ПКМ во время лучей, unload/restart, нехватка эфира у любого плательщика в последнем тике и повтор уже завершённого commit. Платный срыв: владелец дальше 5 блоков, урон моба/мира, смерть или выход. Помощник, покинувший условия, выбывает без срыва, его доля переходит ведущему.

## 6. Атомарный commit, promote и списания

### Проверки и плательщики

Порядок отказа на старте и в последнем тике: владелец/настоящая вещь и stage → `ManaRules.reserve(owner) ≥ reserve_gate` → shards только если включены → эфир → пьедесталы. Первая ошибка выводится одной строкой до 55 знаков, ничего не меняется.

`P = max(3, ceil(mana_percent × R / 100))`; для `mana_percent=35`: R=30/32/38/49 даёт P=11/12/14/18. Ворота проверяются только у владельца. Участвуют владелец и не более трёх допущенных присевших игроков в радиусе 4, найденные в последнем тике. При `N` плательщиках каждый получает `floor(P/N)`, первые `P mod N` в детерминированном порядке — ещё по 1; сумма строго P. При P=11 и N=4 вклады `3+3+3+2`.

До любой мутации последнего тика одним snapshot проверяются nonce, отсутствие abort flags, structure и claims, centre identity/revision/stage, точные offering stacks/counts/components и `ManaService.centi(player) >= share × 100` у каждого. Запасов/reservation нет; между проверкой и commit не допускается выход из server thread.

### Одна фаза записи

После успешного preflight нет fallible операций. В одном tick и под одним nonce-guard выполняются:

1. точное потребление каждого offering;
2. списание осколков только при включённой цене;
3. списание ровно назначенных вкладов через [`ManaService.spend`](../src/main/java/dev/veldar/mana/ManaService.java), с заранее доказанной платёжеспособностью всех;
4. [`MasterService.promote`](../src/main/java/dev/veldar/master/MasterService.java) с `new Promotion.Stage(2)`, `PromoteSource.RITE`, `force=false`;
5. регистрация `+8`, Зарубка и сообщения, обновление centre stack через [`Reconciler.reconcile`](../src/main/java/dev/veldar/access/Reconciler.java);
6. переход в IDLE и освобождение claims.

Для шага 4 в `MasterService` требуется atomic-promote seam: preflight подтверждает тот же master instance/revision и возможность результата `CHANGED`, а mutation не может завершиться `UNCHANGED`/`UNAVAILABLE` после списаний. Любой неожиданный статус до фазы записи — бесплатный отказ. Нельзя считать `UNCHANGED` успешным обрядом и нельзя вызывать непроверенный promote после необратимых списаний. `promote` по-прежнему обновляет `stage`, `peak`, один revision, master view и loadout; второй ACTIVE-эффект этим не реализуется.

`+8` добавляется к резерву, но не к текущему эфиру: после оплаты баланс остаётся `Z-P`, новая глубина пуста. Не вызывать `ManaService.fill`/`add(+800)`. Награда привязывается идемпотентно к owner UUID и genuine instance UUID; повтор того же nonce или уже выполненного повышения не даёт второй `+8`, Зарубку или списание.

Новая pinned Зарубка «Узнала руку: день N» добавляется через [`Artifacts.addNotch`](../src/main/java/dev/veldar/artifact/Artifacts.java) и `Notch.day(server)` один раз. Следуют title «Узнала руку», сообщение второй силы, `Component.keybind("key.veldar.recall")` о будущем Призыве и текст контракта 60 секунд без штрафов холода. Самих механик Призыва и холода нет.

При платном срыве offerings и centre не расходуются; при `shards_enabled=false` штраф осколками отсутствует. Эфирный штраф — половина P по тому же точному распределению. Сначала проверяются все плательщики, затем в один tick списываются все доли; если полный штраф невозможен без частичных списаний, никто не списывается. Повторный abort по nonce — no-op.

Остаточный vanilla риск аварии процесса между независимыми сохранениями чанков и player attachment не скрывается; защита от него — полный backup, а не resume/refund.

## 7. Сеть, клиент, сервер и VersionCheck

- Новых custom payload нет. Видимые stacks и разрешённая transient display-проекция передаются существующими `ClientboundBlockEntityDataPacket`/`getUpdateTag`; stocks, payer balances, claims, owner book checks и nonce клиенту не раскрываются.
- [`CrucibleRenderer`](../src/client/java/dev/veldar/crucible/CrucibleRenderer.java), `PedestalRenderer` и новый `CrucibleVisuals` не вычисляют права, плату, layout или commit. Частицы/звуки посылает сервер; client source set не попадает в server classes.
- Успешный `promote` использует существующие `MasterService.registryChanged`, `VeldarNetworking.broadcastView` и `LoadoutService.invalidateAll`. Title, chat и `Component.keybind` идут vanilla packet API; новый recall keybind не регистрируется.
- [`VersionCheck`](../src/main/java/dev/veldar/net/VersionCheck.java), `VersionHelloPayload` и `VersionReplyPayload` не меняются. Точный `equals` остаётся; protocol version не добавляется. Клиент без мода, клиент `0.3.3` и сервер `0.3.3` с клиентом `0.3.4` отклоняются.

## 8. Ritual JSON, tags, datapack и `/reload`

### Таблица и валидация

Новый независимый loader в `dev.veldar.ritual` регистрируется через Fabric `DataResourceLoader`, по образцу [`UpgradeLoader`](../src/main/java/dev/veldar/upgrade/UpgradeLoader.java), с `FileToIdConverter.json("ritual")` для `data/<namespace>/ritual/*.json`. Он не расширяет `PowerTableLoader` или `UpgradeLoader` и не меняет их форматы.

Встроенные `data/veldar/ritual/<master>_stage_2.json` для всех десяти содержат `master`, `step=2`, `reserve_gate=30`, `mana_percent=35`, `shards_enabled=false` и четыре pedestal requirements. Дар соответствует PLAN; Сплав — `minecraft:iron_ingot ×2`; Память — `veldar:ritual_memory/tier1 ×6` с встроенной `minecraft:rotten_flesh`; Рука — signed book с `WrittenBookContent.author()`, равным имени текущего владельца. Для Гула Дар отдельно требует rotten flesh ×16, поэтому южные ×6 не засчитываются в северные ×16. Для Змееуста matcher обязан проверить tipped arrow с poison component, а не любой `minecraft:arrow`.

Publication строже partial-valid поведения `UpgradeLoader`:

1. prepare читает и декодирует файлы, apply на server thread проверяет всю таблицу;
2. malformed JSON, IO/codec error, неизвестный master/item/tag/component, duplicate definition, wrong step/count/percent/gate/shards, отсутствующий мастер или неполный набор из десяти — ошибка всей публикации;
3. при любой ошибке прежняя immutable volatile table остаётся активной, ошибки логируются с полным resource id и суммарно сообщаются online admins; сервер не падает;
4. при отсутствии ошибок одно присваивание публикует полный snapshot. Нет частично обновлённых мастеров и нет обхода через встроенный fallback;
5. `SERVER_STOPPED` очищает published table. Тестовый `reloadFrom` использует тот же parse/validate/publish без глобального `/reload`.

Ritual snapshot фиксируется при старте обряда. `/reload` не меняет centre/pedestal NBT, stocks, записи мастеров, reserves, текущий snapshot или claims. Активный обряд завершается по старой валидной записи либо отменяется бесплатно при явной инвалидации; новый обряд видит только целиком опубликованную новую таблицу.

Tags ограничены `data/veldar/tags/item/ritual*/**`; прежние power/upgrade JSON, recipe и loot не переносятся в ritual loader. Удаление tag/файла datapack обрабатывается той же all-or-nothing валидацией. Отсутствие прежней таблицы при ошибочной первой загрузке означает отсутствие доступных обрядов, а не свободный promote.

## 9. Старые миры, backup и откат

- Мир `0.3.3` открывается без DFU/offline pass. `item`/`stocks`, master records, `ArtifactData`, инвентарь и текущий эфир сохраняют значения. Новые `ManaGrowth` поля необязательны; отсутствующие camps/anchor/stage-source означают ноль.
- Поставленные Горнило и пьедесталы не пересоздаются. Старый block entity update tag остаётся читаемым, новые display-поля не сохраняются. Datapack без `ritual/` получает встроенные десять определений; его старые ресурсы не переименовываются.
- Перед обновлением обязателен backup всего мира; миграция проверяется на копии. Нельзя проверять на единственном оригинале.
- **После записи новых данных откат только полным восстановлением backup.** Запуск мира старым `0.3.3` jar после camps/anchor/+8/ступени 2 или ritual commit не поддерживается: старый codec может отбросить неизвестные поля, а старый код не знает новых игровых инвариантов. Удаление полей/блоков вручную не является поддерживаемым откатом.
- Если обновление не начиналось или новых сохранений нет, возврат к исходной копии `0.3.3` возможен; смешанные клиент/сервер при этом всё равно запрещены VersionCheck.

## 10. Обязательные проверки

Все сценарии автоматические; живой плейтест их не заменяет. Старые тесты и утверждения не ослабляются.

### Данные, старый мир и резерв

1. Codec `ManaGrowth`: старый NBT, defaults, camps из 0/1/4/5 разных structure starts, повтор одного start, одинаковый structure id в разных позициях/мирах, детерминированный encode, death copy и restart-модель.
2. Матрица тир 0–3 × camps 0–4 × anchor 0/1; одиночные маршруты из раздела 3; повтор события не повышает reserve и не делает dirty. `ManaService.reserveChanged` меняет max, но не добавляет текущий эфир.
3. Реальная копия мира `0.3.3`: master/artifact/inventory/crucible/pedestal/stocks/mana равны до обряда; после reload и повторного сохранения смысл не меняется.
4. Десять shipped JSON parse; каждый предмет и component существует в Minecraft 26.3; malformed/unknown/wrong count/duplicate/missing master/tag отклоняют всю новую таблицу и сохраняют прежнюю. Удаление и восстановление файла, повторный reload, server stop/start.

### Обряд и атомарность

5. Все десять solo stage-2 smoke; ворота 27/29/30; R=30/32/38/49; 1/2/4 игрока и точные вклады, включая P=11 при N=4; gate только у владельца и допуск helpers.
6. Успех: exact shrink с остатком stack, P в сумме, один revision, stage/peak=2, один `+8` с пустой новой глубиной, одна pinned Зарубка/title/вторая сила/keybind/60-секундный текст. Нет реальных новых ACTIVE/Recall/Chill эффектов.
7. Повтор, double-click и повторный nonce не расходуют и не награждают. Нехватка любого payer в последнем тике — ноль изменений. Выход helper переносит долю; плата всегда строго P.
8. PvP — бесплатно; дистанция, mob/world damage, смерть, logout — один платный срыв без частичных списаний; разрушение Горнила/пьедестала, структура, centre/owner swap, Shift+ПКМ — бесплатно. Во всех исходах claims очищены.
9. Unload/restart mid-rite: нет active state/resume/hidden/escrow, counts и предметы на месте. Два Горнила с общим пьедесталом не захватывают его одновременно; stop/unload/setRemoved не оставляют claim.
10. Hopper/dispenser не имеют доступа; обряд не создаёт item entities. Break даёт содержимое ровно один раз. Чужая вещь, невыданная вещь, allowed-не-owner не получают силу. Отсутствуют lost/hidden/duplicated items.

### Сеть, ресурсы и сборка

11. Два клиента получают начальные/update tags, renderer не видит stocks и не удерживает block entity. `VersionCheck` принимает только `0.3.4` с `0.3.4`; прежние master view/power table round-trips зелёные.
12. `/reload` во время обряда не меняет его snapshot/NBT/claims; ошибочная таблица не публикуется частично; после остановки новый запуск не наследует таблицу или transient state.
13. Проверки задач: `compileJava compileClientJava compileGametestJava processResources processGametestResources`, изолированные server/data/client tests и новые PNG. На интеграции один раз: `git diff --check`, `./gradlew clean build`, `./gradlew runClientGameTest`; затем проверить `build/libs/veldar-0.3.4.jar`, JUnit-отчёты, только новые PNG и `git status`.

Для самого миграционного документа достаточно `git diff --check -- docs/MIGRATION_0.3.4.md`, проверки относительных ссылок и итогового diff; перечисленные игровые проверки обязательны после реализации соответствующих задач.
