# Development notes: Ether (Эфир) economy

Implementation notes for Claude and developers, split from [MANA_ECONOMY.md](../MANA_ECONOMY.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

**Storage and entry points.** The attachments `veldar:mana` and `veldar:mana_growth`, `ManaRules`, `ManaPayload`, the pass once every 20 ticks and the shared JSON settings: [MANA_CORE.md](../MANA_CORE.md), «Для разработки».
- Economy attachments: `veldar:amulet` (UUID of the worn amulet, the item has the component `veldar:amulet_id`); `veldar:ladanka` (charge, without `copyOnDeath`); `veldar:oskomina` (timestamps, persisted). The excess goes into the Амулет накопления in the same once-per-second pass, after accumulation.
- `ManaService.credit(player, amount, Source)` and `debit(player, amount, Sink)` with a log by source.
- The rituals of the Горнило and the Единение are JSON in `data/veldar/mana/` and `data/veldar/ritual/`; the power JSON has the field `forge` (only on four of them). Client: `ChillOverlay`, cold signs, the spark of Второе дыхание.

**Ether rites and other growth sources** (rules: [MANA_CORE.md](../MANA_CORE.md), «Обряды Эфира»).
- Ether rites (awakening 0.2, saturation and abyss 0.4, ascension 0.6): interception of the block click on the structure centre; the condition «присел и держит 10 секунд» (15 for abyss and ascension) is counted by the server (no client packet, progress is not stored); a move over 3 blocks or damage resets it and spends nothing. The structure is checked by a pattern (blocks, y limits, light level at the centre, open sky) shared with the tooltip and the Изборник page; the offering (rite 2: item entities thrown into the water; rites 3 and 4: the items of the offering) is consumed only on completion. Order and one-time flags are in `veldar:mana_growth`. Structure names: «кострище», «колодец», «провал», «шпиль». Whether players build them or find them is open (QUESTIONS 1); the default is built.
- Anchor: interception of the block click; the condition «присел и держит 5 секунд» is counted by the server. Anchor: `RespawnAnchorBlock.CHARGE` (verified in the jar).
- Camp: a tick over the players near a lit campfire in a structure, 60 seconds, reset on damage, a record of the structure start. Verified in the 26.3 jar: tag `#minecraft:abandoned_camp`, 18 structures, a campfire in the campsite building, `StructureManager.getStructureWithPieceAt`, `CampfireBlock.isLitCampfire`. Not verified: how many camps there are in the world.
- Поминки: at a standing obelisk of `veldar-graves` via the module's lookup of the obelisk at a position and the death record (see [MASTER_POWERS.md](MASTER_POWERS.md)); anti-farm marks in a small SavedData.
- Sizes on the scale of [ROADMAP.md](../ROADMAP.md) (S 0,25 of a step, M 0,6): Ether rites: structure check 0,3 inside step 0.2.5 (1,1 with the sign row), rites 2 and 3 +0,6 inside step 0.4.7, rite 4 +0,4 as step 0.6.11; camps and anchor together M, Поминки S 0,3 (in the Гул estimate, step 0.4.9), Частица эфира S (in the estimate of [MANA_MOBS.md](../MANA_MOBS.md)).

**Island deeds (Дела острова).** Identifiers verified in the 26.3 jar: `story/cure_zombie_villager`, `adventure/hero_of_the_village`, `nether/distract_piglin`, `nether/summon_wither`, `adventure/totem_of_undying`, `adventure/lightning_rod_with_villager_no_fire`.

**Activity.** `ServerPlayer.getLastActionTime()` exists in 26.3 (javap 21.10); the timestamp is reset by the input packet handlers, so a macro keeps the player «активным»; caps protect against macros.

**Slot.** Virtual: the server checks once per second, on death the amulet goes into the obelisk with the ordinary items (`veldar-graves`, the fork of Universal Graves, takes the whole `Inventory`); if the slot lives outside `Inventory`, the module's inventory-mask API (inherited from Universal Graves) connects it to the obelisk in 0.7 (see [MASTER_POWERS.md](MASTER_POWERS.md)). Trinkets Updated 4.2.1+26.3 (MIT, the only slot API on Fabric 26.3) only after a spike of 1-2 hours. To check:
- the bundled Yumi and its license (not inspected); a build on Fabric API 0.160.5 versus our 0.162.0, a run of our game tests;
- the slot via data: `data/trinkets/entities/veldar.json` (`chest/necklace`), admission by the tag `data/trinkets/tags/item/chest/necklace.json` only for `veldar:kresalo` and `veldar:ladanka`; `drop_rule: keep` or the inventory mask above (otherwise the amulets drop past the obelisk) and a game test «смерть с обелиском смертника»;
- logic through `TrinketCallback` and `TrinketsApi.getAttachment(player)`; `StrangerGuard` iterates only `HUMANOID_ARMOR`, so the slot is invisible to it (a fix is needed);
- in `THIRD_PARTY_NOTICES`: the MIT text, the Trinkets copyright (Ploszaj 2019-2024, Patbox 2025-2026), the licenses of the bundled libraries.

**Амулет возобновления and Амулет накопления.**
- Амулет возобновления HUD: an orange line `0xFFE8913A` (like the flask fill). Амулет накопления HUD: the right edge of the flask frame (`cx-124, H-37, 1x34`) in honey `0xFFE0A040`, from bottom to top by `round(34 x заряд / 20)`; the HUD gaps are not touched.
- Амулет накопления tests: chest, shulker box, ender chest, item frame, throwing out, death, logout and login, item clone, a second instance, consent of two crouching players, cooldown for 10 s. Амулет возобновления tests: the action line at 480x270; Shift+Z with two Z-powers.

**Third-party mods.** There is no ready-made mana library for 26.3. Mana Attributes 4.0.0 (MIT, built for 26.1 only) is a blueprint for the attribute and the injections into `Player.createAttributes`; if lines are copied, `THIRD_PARTY_NOTICES` needs the MIT text and «Copyright (c) 2024 TheRedBrain»; it is unsuitable as a dependency (no 26.3, pulls in Fzzy Config, TDL-M). Do not use: Pentamana (GPL-3.0), Magicraft (AGPL-3.0), Arcana Novum (OSL-3.0), Ohmega and Iron's Spells (ARR), Spell Engine, Curios (on 26.3 only NeoForge), Accessories (no 26.x), Trinkets Continued and Trinkets Emi (no 26.3).

**Art.** 3 item icons (Настой, Амулет возобновления, Амулет накопления; Выжигание осколка is the shard itself) and 1 sign («Очаг разгорелся»), all 16x16 placeholders drawn in code or recolors of vanilla ones by a script. The signs «Пресыщение» and «Передача эфира» are not needed (a hint and the refusal text). The cold signs and the Частица эфира icon: [MANA_CORE.md](../MANA_CORE.md) and [MANA_MOBS.md](../MANA_MOBS.md).
