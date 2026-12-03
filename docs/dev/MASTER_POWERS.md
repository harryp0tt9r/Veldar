# Development notes: Master powers overview

Implementation notes for Claude and developers, split from [MASTER_POWERS.md](../MASTER_POWERS.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

- **Checked against bytecode and API 26.3.** Natural spawning is impossible closer than 24 blocks to any player (`NaturalSpawner.isRightDistanceToPlayerAndSpawnPoint`, 576 = 24 squared), so the Караул has no light. Vanilla `ZombieVillager.startConverting` itself removes Weakness and applies Strength: the autotest keeps a whitelist of exactly this one pair and after each power checks that the effect lists of the player and the target are unchanged. `ItemEntity.age` is private, `setExtendedLifetime()` sets -6000.
- **«Враг»** checks the shared `CanAffect` node: a mob of type `Enemy`, not from the tag `#veldar:bosses` (vanilla has no boss tag). «Вставшие» is the tag `#veldar:risen`.
- **H key.** The dispatcher goes "hand first, then armor": with a master weapon in hand, H does not reach the armor (Порука, Перекладные), a test is needed. `MAX_Z = 2` is the number of Z powers per press, not related to stages.
- **Risky hooks, by cost of a mistake:** `ALLOW_DEATH` and damage types `veldar:debt`, `veldar:oath`; the obelisk module `veldar-graves` (a fork of third-party code that holds a dead player's whole inventory in a block entity); the world-editing corruption engine of the obelisk (`dev.veldar.grave`, 0.3.14: it replaces blocks around a Rooted obelisk and must restore them exactly); the recall «Призыв» (0.3.15: it reissues a master and strips the old stacks everywhere, a mistake is a duplicate or a lost item, see "Recall (Призыв)"); the damage mixin M3 (`LivingEntityMixin` on `getDamageAfterArmorAbsorb` / `getDamageAfterMagicAbsorb`, not `hurtServer`) and its `DamageHooks` chain (Сухота, the chest rider, Гон, Берсерк, the mace cap, the Набат edge; Радуница later); launching a player by velocity; Калитка (visibility and piglin memory); private signatures that float between 26.x; own blocks with ticks; search through loaded chunks and traversal of projectiles; synchronization of signs and Эфир.
- **Drops.** The cost class for passives ("by the drop", `ManaService.drip`) is described in [MANA_CORE.md](MANA_CORE.md), «Drops».

## Death graves (veldar-graves, the obelisk)

The one place for the obelisk layer; the cards (`powers/earth_rumble.md`, `powers/night_hag.md`) link here. Rules for the player: [MASTER_POWERS.md](../MASTER_POWERS.md), «Обелиск смертника (после каждой смерти)»; every number that is a game rule lives there. The death container is the «обелиск смертника», a real block of our mod made by the module `veldar-graves`; the whole inventory, master items included, lies inside it, and a stack leaves only through a player's hand, through `removeStack` (the recall of «Призыв», see "Recall (Призыв)") or through the protected drop path on an admin removal. Two layers: the module (container, states, access, drain, hooks) and the corruption engine in the main mod (see "Blackening").

### Module, licence and shipping

- **Fork.** Universal Graves (Patbox) 3.13.0+26.3, Fabric, published 2026-09-10, LGPL-3.0-only, copied into our repo as the separate Gradle module `veldar-graves` (own mod id, own jar). Version pinned to 26.3. On a Minecraft update we port the module ourselves; world backup before every update.
- **Keep:** death capture of all slots (other mods' slots through its inventory-mask API), XP by the vanilla rule, safe-spot search, restore to slots, the death compass, admin open (creative plus permission).
- **Strip:** Polymer and the text-display visuals: no `eu.pb4:polymer-*` dependency, no virtual block, no packed icons. The upstream grave protection too: nobody is refused at the grave, in any state. Every player has our client mod, so the visual is a real block with a block entity renderer.
- **Add:**
  - the obelisk block and renderer;
  - the state and power fields (section "States and expiry");
  - access for anyone at any time (chest view, owner restore), XP to the first opener;
  - the drain by power band;
  - the per-obelisk tick hook and the events of "Hooks";
  - `removeStack(obeliskId, instanceUuid)` and the capture hook for master stacks (the recall, "Recall (Призыв)");
  - no self-destruction and no drop: stacks never fall out.
- **Shipping.** The main mod includes the module as a nested jar (Fabric jar-in-jar, `include(project(":veldar-graves"))`). The nested jar carries `LICENSE` (the LGPL-3.0 text), Patbox's copyright notice and `CHANGES.md` (a list of our changes). The server kit holds `veldar-graves-<version>-sources.jar` next to it, so anyone can read, change and swap the module.
- **Why a separate module.** The LGPL lets a program under other terms use an LGPL library when the library stays a separate, replaceable piece with its own licence, notice and source. Then our code keeps our terms (All-Rights-Reserved). Pasting their files straight into our own sources would make them part of our work, and the whole mod would fall under the LGPL. So no copied file lives outside `veldar-graves/`, and the main mod reaches it only through its API and events. Our edits inside the module stay LGPL and ship in its sources jar. For the same reason the module gets only the state and power fields, the open-to-all access, the stack-removal call and capture hook, the tick hook and the events; the corruption engine, the two blocks, the flower, the powder, the records and the commands live in the main mod (package `dev.veldar.grave`), so our new code keeps our licence and the fork stays small.
- **Size.** Step 0.2.7 = 1,3: fork and strip Polymer 0,5; obelisk block and renderer 0,2; drain with могильщик 0,15; state and power fields, access for everyone 0,05 (no owner window, no killer bypass, no protected-stack filter); death record and tests 0,25; void death to last ground 0,15. The blackening is a separate step (0.3.14, see "Blackening").

### Obelisk block

- Two blocks high: the lower half carries the block entity, the upper half is a shell that forwards use. Placement uses the upstream safe-spot search for a 2-block column.
- The block entity stores owner, cause of death, killer-is-player flag, creation game time, a flag set at creation when the corruption engine exists (0.3 and later), state, power, `xp` (paid to the first opener, then zeroed) and all stacks (slots of other mods through the masks). Owner name, cause, state and power band are synced to clients. The engine's own per-obelisk data (counters, last working time, at most 64 candidates) is keyed by the obelisk id and owned by the main mod.
- `BlockEntityRenderer` (client): the name and the cause carved on the faces. Fresh and Open: a faint emissive glow. Rooted: the glow fades to slow ash particles at the base. Memorial: dark, the faces show only «Смерть» and the owner's name. A simple model and texture of our own; the stone obelisk is the only visual.
- **Opening:** one rule for every state (FRESH, OPEN, ROOTED, MEMORIAL). Rules for the player: [MASTER_POWERS.md](../MASTER_POWERS.md), «Обелиск смертника (после каждой смерти)».
  - Anyone opens any obelisk at any moment, right after the death and later, and takes any stack through the chest view (the upstream grave GUI): ordinary stacks, master stacks, artifact copies, blanks, amulets, the Hearth item. No owner-only window, no killer bypass, no допуск filter, no protected-stack filter: the upstream grave protection is switched off and nothing is checked on open.
  - The owner's ПКМ opens the same view as everyone's; the owner's Shift+ПКМ restores every stack to its slot (masked slots too), overflow stays inside the obelisk (nothing ever falls out; swapped 27.10).
  - Master stacks that overflow on a restore take the protected drop path (never despawn, invulnerable, fire and lava proof, void rescue).
  - A master stack taken by a stranger does not serve him: StrangerGuard (0.1.8) refuses hits, digging, use and wear. From stage 2 the owner recalls it ("Recall (Призыв)"); before stage 2 an admin reissues it (`/veldar give <item> ... reissue`) and the carried stack becomes a twin.
  - **XP** goes to the first player who opens the obelisk, owner or not: paid on that open, the stored `xp` zeroed, later opens get none. XP does not count for "not empty" (the root check and emptying look at stacks only). Admin removal and breaking an empty MEMORIAL drop any stored XP as orbs.
- **Emptying:** an emptied FRESH or OPEN obelisk is removed (`REMOVED(EMPTIED)`), whoever took the last stack, a player or the recall through `removeStack`; nothing blackens. An emptied ROOTED obelisk is not removed: it keeps spreading until the flowers take its power, then it stays as a MEMORIAL until someone breaks it (if looting removed it, a passer-by would end the blackening and the flower would have no job). An emptied MEMORIAL stays until broken.
- **Protection of a living obelisk (Fresh, Open, Rooted):** unbreakable in survival, blast-proof, immovable by pistons. `ServerLevel.mayInteract` plus an explicit skip: копание 3x3, Ров, Обкоп, «Рубка целиком» (Undercut) and Засыпь never break any obelisk, Memorial included.
- **Memorial break:** by hand, by anyone, only when empty; it drops nothing but stored XP orbs. While any stack is inside the break is refused before the block changes, with «Внутри вещи Вани.» (owner name inserted); a break never throws items out.
- **Admin removal** (`/veldar obelisk` or a creative break with permission): stacks leave through the protected drop path, XP as orbs, `REMOVED(ADMIN)`, the revert job starts.

### Drain tick

- Once per 20 ticks over the in-memory registry of standing obelisks (filled on chunk load): collect the set of players within 6 blocks of any draining obelisk (a set, so several obelisks do not stack); the owner is not excluded. Skip creative and spectator; skip a player inside a live Свеча circle (the shared circle registry of [powers/night_hag.md](powers/night_hag.md)); skip the Гул Земли owner whose main-hand stack is his master shovel («могильщик»; the off hand does not count); skip everyone within 3 blocks of an obelisk while a Поминки rite runs at it.
- The share comes from `obelisk.drain_share_by_power` by power band only: power 100-67 uses the first entry (FRESH, OPEN and a new ROOTED obelisk are all at power 100), 66-34 the second, 33-1 the third; power 0 (a MEMORIAL) drains nothing and is not in the set. For everyone else subtract share x R (the reserve, [MANA_CORE.md](MANA_CORE.md)) from the current Эфир, floor 0. Values: [MASTER_POWERS.md](../MASTER_POWERS.md), «Обелиск смертника (после каждой смерти)».
- It is not a spend: no `ManaService.cost`, no tier, no «вполсилы», no lock, and no Ether noise, so Ищейка and the other чуткие do not hear it. Cold thresholds read the lowered Эфир as usual; in 0.2 there is no cold yet.
- On entering the radius (not while he stays, at most once per 60 s) the player gets a low sound and a particle trail to the obelisk; no text line.

### States and expiry

- **States:** FRESH, OPEN, ROOTED, MEMORIAL (stored as an enum next to the power, 0-100). The player never sees these names; the Russian document describes the behaviour. What each means:

| Enum | When | Removed when emptied | Power | Drain |
|---|---|---|---|---|
| FRESH | before minute 30 | yes (`REMOVED(EMPTIED)`) | 100 | 2% |
| OPEN | minute 30 passed without rooting (root check failed, 0.2, or created before 0.3); stays OPEN for good | yes | 100 | 2% |
| ROOTED | root check passed (0.3+) | no, keeps spreading | 100 down to 1 by flowers | by power band |
| MEMORIAL | only from ROOTED at power 0 (`DIED`) | no; broken by hand when empty | 0 | none |

  Transitions:
  - FRESH ends at creation game time + `obelisk.fresh_ticks` (time to the root check; the owner-only window is gone). Downtime does not count (no real-time mode). The block entity ticks while its chunk is loaded; a chunk loaded late runs the check on its first tick. The module then fires `FRESH_ENDED(obelisk, outcome: OPEN | ROOTED)`; MEMORIAL is never an outcome.
  - In 0.2 the outcome is always OPEN (the engine does not exist). An obelisk created before 0.3 has no engine flag: it ends FRESH as OPEN and stays OPEN for good.
  - From 0.3 the main mod supplies the root check (a callback the module calls at minute 30; the module knows nothing about the Hearth or the caps). A pass gives ROOTED with power 100. A failure gives OPEN and **nothing else changes**: the obelisk stays, drains 2%/s and is removed when emptied, exactly like an obelisk of 0.2. It never turns into a MEMORIAL at minute 30.
- **Root check:** a pure function of the record and the level, so it is testable without a world. It reads: dimension (Overworld only), killer-is-player flag, stack count (not empty), distance to the nearest lit Последний Очаг via `HearthService.status` and, from 0.7, to an Оберег (`obelisk.root.hearth_distance`), the Rooted obelisks within `obelisk.root.spacing`, the owner's and the level's Rooted counts (`per_owner`, `per_level`), and the engine flag. Conditions in words: [MASTER_POWERS.md](../MASTER_POWERS.md), «Обелиск смертника (после каждой смерти)».
- **Power:** ROOTED starts at 100 and only the flowers lower it (`POWER_CHANGED`); at 0 the engine fires `DIED` and the module sets MEMORIAL. FRESH and OPEN stay at 100, the flowers never act on them.
- **Removal:** `REMOVED(obelisk, reason: EMPTIED | BROKEN | ADMIN)`. FRESH and OPEN are removed when emptied (by a player or by `removeStack`); a ROOTED one is not; a MEMORIAL only by a break.

### Blackening (main mod, `dev.veldar.grave`)

A Rooted obelisk darkens ground around it and the flowers undo it. Model: the vanilla sculk catalyst plus the Thaumcraft 4 Ethereal Bloom; no biome edits, no random ticks. Rules and numbers: [MASTER_POWERS.md](../MASTER_POWERS.md); the keys are in "Config preset". Step 0.3.14 [!], 1,6: start of blackening at minute 30 and power 0,1; spread engine 0,35; chunk records and revert jobs 0,25; two blocks 0,15; flower with the fallback recipe 0,2; obelisk without power («Смерть») 0,1; commands 0,05; tests 0,2; Обкоп (ring, fence veto, gaps) 0,2. The real flower recipe is +0,05 in 0.4.6, the powder +0,15 (optional) in 0.4.7, the spawn bonus +0,05 in 0.5.4.

- **One owner.** The Rooted obelisk drives everything from its block-entity tick (the module's tick hook `OBELISK_TICK`); blackened blocks have no random ticks and no block entity.
- **Blocks.** `veldar:blackened_earth` (from the tag `#veldar:blackens_to_earth`: grass block, dirt, coarse dirt, podzol, rooted dirt, mycelium, moss block) and `veldar:blackened_stone` (tag `#veldar:blackens_to_stone`: stone, granite, diorite, andesite, tuff, deepslate). The original state is recorded, so two blocks cover every source.
  - Shape, light, opacity and sound as the source, so a conversion needs no relight and causes no pathfinding churn. Not flammable; piston reaction BLOCK.
  - Loot: dirt or cobblestone; silk touch and pick block give dirt or stone, never the blackened block.
  - `blackened_earth` keeps plants, grass does not spread onto it, bone meal does nothing, and it stays out of the animal spawn tag (verify the tag name on 26.3).
- **Never converts.** Anything outside the two tags (sand, gravel, clay, mud, snow, ice, ores, cobblestone and crafted blocks, logs, leaves, farmland, paths); block entities; a cell with fluid or a non-replaceable block above; the Hearth zone and the Оберег zone; anything beyond the world border; a cell a claim mod vetoes (an event the engine asks before each conversion, default allow). Player-placed dirt or stone counts as ground and comes back exactly.
- **Spread step.** One step converts one cell that is a face or edge neighbour (18-neighbourhood, no corners) of a blackened cell or of the obelisk base, has air, a replaceable plant or a snow layer above, lies within the radius cap and the vertical window, and is not a fence column. The candidate nearest the obelisk wins, ties broken by a seeded `RandomSource` (the same seed gives the same disk): a compact disk, no tendrils. While a flower works on the obelisk, no step runs. Working = the obelisk chunk is block-ticking and a survival or adventure player is within `corruption.working_radius`.
- **Chunk safety.** Every neighbour read is guarded by `shouldTickBlocksAt`; a plain `getBlockState` can load a chunk synchronously. A candidate in a non-ticking chunk waits (it is never skipped and loads nothing). `setBlock` goes out with the clients-only flag and no neighbour updates.
- **Records.**
  - Persistent chunk attachment `veldar:blackened`: (obelisk id, position, original state).
  - The obelisk keeps power, state, counters, last working time and at most 64 candidates.
  - A restore checks the block is still that obelisk's; stale records (explosion, digging) are dropped. Breaking a blackened block by any means removes it and its record, power unchanged.
  - Records of a dead or missing obelisk restore lazily on chunk load, 16 per tick.
  - Restore rule: the recorded state; without a record earth becomes a grass block (air above) or dirt, stone becomes stone.
- **Jobs and budgets.** One level-wide queue: at most `corruption.level_budget_per_tick` block changes per tick across the spread, the flowers, the shrink revert (blocks beyond the current radius cap revert, `corruption.shrink_per_s`, power unchanged), the death revert (`corruption.death_revert_per_s`, rim inward) and the lazy restores. Catch-up after downtime or a long unload: at most `corruption.catch_up_max` missed steps, one per second. Lifetime budget `corruption.budget` conversions; then the spread stops, the power stays.
- **Flower** (`veldar:cleansing_flower`, no inventory, no screen). It acts only within `flower.reach` of a Rooted obelisk; elsewhere it is an ordinary flower and does not age. The obelisk's tick finds its flowers (a per-obelisk list, so a flower without an obelisk costs nothing); each working flower pulses every `flower.pulse_ticks`: it restores the nearest blackened block of that obelisk within `flower.restore_radius` of the flower (if any) through `restore(pos, cause, lowersPower)` and always lowers the power by 1. After `flower.pulses` pulses it withers into air with white petals. Only the `flower.per_obelisk` nearest flowers work; the rest wait without ageing. Broken before its first pulse it drops itself, after that nothing. When the obelisk becomes a Memorial, flowers that have pulsed wither, the others stay as plain flowers. Where the pulse counter lives (block entity or block state) is decided in 0.3.14.
- **Recipe.** Shapeless. Before 0.4.6: any small flower + 2 bone meal + 1 gold ingot; from 0.4.6: any small flower + 1 shard of Хрусталь + 1 bone meal, and the fallback recipe is removed in the same step (one JSON line plus a test, like the Горнило block recipe).
- **Powder** (`veldar:cleansing_powder`, 0.4.7, optional, cut first): 1 Хрусталь + 1 bone meal gives 4. ПКМ on a blackened block restores the 3x3 around it at once with `lowersPower` false.
- **Memorial.** At power 0 (`DIED`) every remaining blackened block reverts, rim inward, at `corruption.death_revert_per_s`. The obelisk goes dark: no glow, no drain, no spread, no spawn bonus, no ticker.
- **Containment.** Обкоп and Ров of the Гул Земли card ([powers/earth_rumble.md](powers/earth_rumble.md)) add columns to the obelisk's fence (`fence(obelisk).add(columns)`); the spread never converts a fence column while the obelisk lives, whatever lies in it, and refilling a ditch does not break the fence. `isContained(obelisk)` is true after 5 working minutes without a valid candidate. **Gap rule:** a step reaches only an 18-neighbour, so a trench 2 deep stops it: 1 wide on straight runs, 2 wide everywhere (a 1-wide diagonal trench leaks through edge neighbours); a ring of non-ground blocks also works. **Slope leak:** on a slope the trench floor (air above) can be an edge neighbour of ground on both sides, so the spread walks across; the fence closes this for Гул's cuts, a hand-dug trench holds on flat ground only.
- **Spawn bonus (0.5.4).** The engine only answers the query; the multiplier lives in [MANA_MOBS.md](MANA_MOBS.md).
- **Commands and kill switch.** `corruption.enabled` false stops new conversions and flower pulses at once; pending restores still run, so no block stays black. `/veldar obelisk status|stop|cleanse|check`, op only; `status` prints plain Russian lines, never an enum (the lines are in "Config preset"); exact semantics of the others fixed at 0.3.14.
- **PvP and griefing.** A PvP obelisk never roots. A suicide beside someone's farm blackens ground only, outside the Hearth zone, at the normal spread rate; two flowers end it and the carved name shows who did it. A Rooted obelisk kept as a hunting ground is bounded by place fatigue, live limits, the 50% ceiling and the drain.
- **Edge cases.** Many deaths in one spot: only the first roots (spacing). Nether and End: never root. Underwater ground: never converts. An obelisk inside the Hearth distance never roots; outside it only natural floor converts and comes back exactly.

### Hooks (events and calls)

Module (`veldar-graves`) events: `CREATED(obelisk)`, `FRESH_ENDED(obelisk, outcome: OPEN | ROOTED)` (MEMORIAL is no longer an outcome), `REMOVED(obelisk, reason: EMPTIED | BROKEN | ADMIN)`. Per-obelisk tick hook: `OBELISK_TICK`. Queries: obelisks near a position, the obelisk at a position, the record (owner, killer-is-player flag, creation time, state, power). Calls and hooks for the recall ("Recall (Призыв)"): `removeStack(obeliskId, instanceUuid)` removes one stack by master instance (an emptied FRESH or OPEN obelisk is then removed with `REMOVED(EMPTIED)`, a ROOTED one stays), and a capture hook reports each master stack put into an obelisk, so the registry knows where a master lies.

Main-mod corruption service: events `ROOTED`, `CONVERTED`, `RESTORED`, `POWER_CHANGED`, `DIED` (power 0, becomes a Memorial). Calls: `restore(pos, cause, lowersPower)`, `blackenedNear(pos, r)`, `isContained(obelisk)`, `fence(obelisk).add(columns)`.

Consumers, no polling:
- Свеча ([powers/night_hag.md](powers/night_hag.md)): starts its thread on `CREATED`, ends it on `FRESH_ENDED` (either outcome) or `REMOVED`, `candle.thread_max_ticks 36000`; no thread after a player kill. The quiet circle works at any obelisk that drains (FRESH, OPEN, ROOTED); Затеплить with no live thread targets the nearest such obelisk of a non-PvP death within 8 blocks.
- Поминки (Гул Земли card): a rite at any standing obelisk of a non-PvP death (all four enums) through the module record; `REMOVED` breaks a rite.
- Ров, копание 3x3 and Обкоп: `restore(..., lowersPower false)` for blackened blocks they dig out, `fence(obelisk).add` for ring and trench columns.
- The recall ("Recall (Призыв)" below): `removeStack` and the capture hook; the module never reads the master registry.
- Чуткие ([MANA_MOBS.md](MANA_MOBS.md)): the spawn bonus reads Rooted obelisks near a position and their power band.

### Glue (package `dev.veldar.grave`, in the main mod)

- **Void (step 0.2.7, not written in 0.2.6; today `DeathSaves` only refuses to undo a void death):** in our `ALLOW_DEATH` node, for damage type `out_of_world` the dying player is moved to his last ground position in the same dimension (stored every 20 ticks while on ground) before the death is processed, so the obelisk stands on ground. VoidRescue stays as the second net for master stacks that fall out.
- **Amulet slot (0.7):** the module's inventory mask if the slot lives outside `Inventory`.

### Config preset (server kit)

The fork keeps the upstream config format; kept keys keep their names, new keys are ours and are fixed when the fork is cut.
- Module: `obelisk.fresh_ticks` 36000 (the time to the root check; the owner-only window is gone; game ticks, no real-time mode; the upstream self-destruction timer is disabled), `obelisk.drain_radius` 6, `obelisk.drain_share_by_power` [0.02, 0.01, 0.005], `obelisk.drain_period` 20.
- Root: `obelisk.root {per_owner 3, per_level 24, spacing 24, hearth_distance 48}`.
- Engine: `corruption.enabled` true, `corruption.step_ticks` 400, `corruption.radius_by_power` [12, 8, 4], `corruption.vertical` 4, `corruption.budget` 400, `corruption.shrink_per_s` 1, `corruption.death_revert_per_s` 4, `corruption.catch_up_max` 45, `corruption.level_budget_per_tick` 64, `corruption.working_radius` 128.
- Flower: `flower {pulse_ticks 200, pulses 50, reach 16, restore_radius 8, per_obelisk 2}`.
- Upstream grave protection is switched off: anyone opens in every state, no protected-stack filter; the owner restore stays.
- `storage.experience_type` vanilla: min(level x 7, 100) goes in (the LORE rule).
- `placement.restore_replaced_block_after_player_breaking` false: lava does not come back.
- `player_grave_limit` -1, `give_death_compass` true; GUI teleport to the obelisk and remote fetch/break disabled (a free teleport to the obelisk).
- `/veldar obelisk status` prints plain Russian, never an enum: «Обелиск Вани: сила 64, чернит землю, 120 блоков, обкопан.», «Обелиск Вани: землю не чернит.», «Обелиск Вани: без силы.»

### Risks

- **A bug that eats a friend's gear** is worse than any other: the module holds a whole inventory in a block entity. Mitigation: the tests below, version pinned to 26.3, world backup before every Minecraft update.
- **The engine edits the world.** Mitigation: every change is recorded and reversible, nothing loads a chunk, the budget per tick is capped, `corruption.enabled` switches it off, and the tests below cover explosions, pistons, restarts and unloaded chunks.
- **Updates:** on a new Minecraft version the module is ported by us; the cost sits outside the plan.
- **Licence hygiene:** see "Why a separate module"; the build test below guards the nested jar, `LICENSE`, the notice and the sources jar.
- **The recall reissues a master and strips old stacks** ("Recall (Призыв)"): a bug is a duplicate or a lost item. Mitigation: the registry switches to the new instance before the new stack exists, every older copy is then an inert twin, and the tests of "Recall (Призыв)".

### Tests

The module is on the game-test classpath.
- Death in lava, in the void, in the End, by a player, with a master item, with a full inventory; two deaths in one tick; `keepInventory` on gives no obelisk.
- `veldar:artifact` survives death and opening; Reconciler does not flag a master that lies inside an obelisk.
- Drain: the owner and a friend at 6 blocks lose the share of the reserve per second down to 0, nobody at 7; the share follows the power band (FRESH, OPEN and a new ROOTED obelisk lose 2%), a MEMORIAL (power 0) drains nothing; two obelisks do not stack; creative and spectator, a player inside a Свеча circle, and the shovel in the main hand (not the off hand) are not drained; the line is printed once on entering.
- Access: a stranger opens at once, in every state, and takes ordinary and master stacks; the master stack refuses him (StrangerGuard: hits, digging, use, wear); XP goes to the first opener only (owner or not), later opens get none; the owner's Shift+ПКМ restores slots, overflow stays inside, his plain ПКМ opens the view; an emptied FRESH or OPEN obelisk is removed, whoever empties it; a failed root check leaves OPEN, draining, removed when emptied; an emptied ROOTED obelisk stays; a MEMORIAL break is refused while a stack is inside.
- Expiry: the root check at 36000 ticks, each failing condition leaves the obelisk OPEN (never MEMORIAL) and changes nothing else; a late chunk load runs the check on its first tick; an obelisk without the engine flag ends as OPEN and stays OPEN; a ROOTED obelisk at power 0 turns into a MEMORIAL on `DIED`.
- Protection: a living obelisk survives 3x3, Ров, Обкоп, «Рубка целиком» (Undercut), Засыпь, explosions and pistons; a Memorial break is refused while a stack is inside and works when empty (XP as orbs, nothing thrown out).
- Blackening: an unloaded border chunk; a forceloaded chunk without a player (nothing happens); a restart mid-spread; an explosion; a piston; dead-obelisk records in an unloaded chunk; two flowers finish an obelisk and a third waits; an Обкоп ring stops the spread, also on a slope; a hand trench 2 deep and 2 wide stops it on flat ground.
- Обкоп refusals, each with its action-bar line and nothing spent: no obelisk within 16 blocks «Обкоп: рядом нет обелиска.»; the nearest obelisk within 16 does not blacken (FRESH or OPEN) «Обкоп: обелиск Вани не чернит землю.»; power 0 «Обкоп: у обелиска нет силы.»; fence closed «Обкоп: обелиск уже обкопан.».
- Glue: the Свеча thread ends on `FRESH_ENDED` with either outcome and on `REMOVED`; Поминки work at all four states of a non-PvP obelisk; `removeStack` on an emptied FRESH obelisk removes it, on a ROOTED one it stays. The recall tests are in "Recall (Призыв)".
- Build: the mod jar contains the nested module jar with `LICENSE` and the notice; the sources jar is in the kit.

## Recall (Призыв)

The stage-2 rule of all ten master items: from stage 2 the owner presses V and his master item is reissued into his inventory with a trident whoosh and a thunder crack, only if it was last seen in the world he is in. Rules and every line the player sees: [MASTER_POWERS.md](../MASTER_POWERS.md), «Призыв (со ступени 2)». It is not one of the 30 powers: no `PowerGrant` row, no loadout walk (the item is not on you), no tooltip power line. Step 0.3.15, shipped together with stage 2; the ten masters get it alike, so parity does not move. The user's words: «артефакт тпхнится в инвентарь игрока при нажатии кнопки ... (только в одном измерении)».

### Key and help

- **Key: V** (not R). Mapping `key.veldar.recall`, name «Призыв вещи», `InputConstants.KEY_V` (rebindable), payload `recall` with no arguments, the same press edge, gate and throttle as X, Z and H. On a Russian layout V shows as «М».
- **Check of 23.10.2026** with `javap -c` on the user's own client (`~/Library/Application Support/minecraft/mods`, 46 jars, the Fabulously Optimized set; the friends' old 1.21.11 kit ships only the bridge and Fabric API, but Iris is the usual shader mod, so friends with shaders hit the same clash): Iris 1.10.7 binds R to «Reload Shaders» (82), K to «Toggle Shaders» (75) and O to the shader-pack screen (79); Zoomify binds C; Language Reload J (F3+J); Fabrishot F9. So R and K collide. V is free in vanilla 26.3 (`javap -c net.minecraft.client.Options`) and in that set. Recheck the 26.3 versions of these mods when the friends' 26.3 pack is assembled.
- **Help:** the admin help is at 20 of 20 chat rows, so the key folds into the H line: «Р - третья сила и тумблеры, М - призыв.» (the client resolves both key names).
- **Stage-2 promote line:** the owner also gets the grey line «Призыв: V - вещь вернётся к тебе.», built with `Component.keybind("key.veldar.recall")` inside the packet and resolved on the client (the key as bound). It belongs to the promote sequence of [GORNILO_UPGRADE.md](GORNILO_UPGRADE.md).
- **Texts:** the action-bar lines (at most 55 characters) are in the Russian document. Kept here: two masters (admin case) «Призыв: Полоз у тебя · Ночница: не в этом мире»; key name «Призыв вещи».

### Price and order of checks

- **A press, not a hold:** one server tick, no state across ticks (where dupes live), nothing for damage to interrupt.
- **Class and price:** event class, 12 Ether (a third of the stage-2 entry reserve 38) and cooldown 2400 ticks with no memory-tier cut (Призыв exists only from stage 2, and from stage 2 only the stage cooldown applies: user 26.10, docs/QUESTIONS.md «Твои ответы 26.10»), both charged only on success (the item delivered). Every refusal, a full inventory included, spends nothing and starts no cooldown.
- **Outside the remainder rule and the drip line:** `recall` is not in the `event_reserve` set, work powers never keep Ether back for it, and it does not raise the passive line. No amulet, Подпитка, Огрех or crystal copy touches it.
- **Ether check:** 12 / 0,164 = 73 s at reserve 38, 61 s at 49, 38 s at 72 with Второе дыхание: the 120 s cooldown binds everywhere. After death an owner at stage 2 has at least 15 Ether (half of gate 30), so a recall right after the respawn is affordable.
- **Combat hours: silent** (no weapon summoned mid-duel); only the owner's own clock counts.
- **Cooldown store:** a persistent player attachment `veldar:recall` holding the ready game time (overworld clock), kept through death and relog. **Not** `CooldownService`: its static map is pruned on LEAVE since 0.1.9 (A57), so a relog would reset it.
- **Order of checks** (the first failure answers, nothing spent):
  1. The player owns a master (`MasterRegistry.ownedBy`; допуск does not count).
  2. That master is at stage 2 or higher (an owner change drops it to 1).
  3. The combat clock of the presser.
  4. No **genuine** stack of it already on him: inventory, armor, offhand, cursor (twins do not count; his own ender chest is not "on him").
  5. The registry entry has `mirror` and `seen` (entries minted before 0.3.15 get them the first time the sweep or a capture sees the genuine stack). This check comes before the world check, because without `seen` the world is unknown.
  6. `seen.dimension` equals his current dimension. The refusal says only «не в этом мире», never where.
  7. Cooldown, then Ether.
  8. A free place for the stack: the selected hotbar slot if empty, else a free slot. Without one the line is «Призыв: в сумке нет места.». This check runs before the registry switches, so nothing is reissued, retired or removed on refusal.
- **Two masters (admin case):** one press recalls each owned master that passes checks 2, 4-6 and 8 (free places counted together); one price, one cooldown; the action-bar line joins the parts with « · ».

### Where it pulls from

Nothing is fetched: the item is **reissued in place**. The registry switches to a new instance first; the old stack becomes a retired twin, removed now where loaded, else when touched.

| Where the old stack is | Removal |
|---|---|
| Online player: inventory, cursor, open menu, ender chest | now |
| Obelisk (anyone's) | now through the module (`removeStack`) if the module can edit the stacks with the chunk unloaded; else on the obelisk's `BLOCK_ENTITY_LOAD` (twins are purged before the root check runs). An emptied obelisk that does not blacken disappears (`REMOVED(EMPTIED)`); a blackening one stays |
| Горнило centre slot | now if loaded, else on its block-entity load; a rite in progress stops for free (centre item changed) |
| Ground, item frame, armor stand, mob, chest vehicle, copper golem | now if loaded, else `ServerEntityEvents.ENTITY_LOAD` |
| Chest, barrel, dropper, dispenser, decorated pot | now if loaded, else on open or `BLOCK_ENTITY_LOAD` |
| Offline player | his JOIN sweep (inventory, armor, offhand, ender chest); **his player file is never read or written** |
| Hopper, shulker box (block or item) | a master may lie there since 0.2.14 (Protection.containerRefused keeps out only the Hearth item); a shulker box item with a master is kept from despawn and the void (Protection.holdsProtected) |
| Bundle | impossible (BundleContentsMixin) |
| Unloaded chunk, `/kill`-ed or lost stack | nothing to remove; the recall still works |

### Implementation

- **`MasterEntry`: three optional codec fields** (the 0.3.2 `tuning`/`peak` pattern, the format stays 1):
  - `mirror`: the genuine stack's `DataComponentPatch` minus `veldar:artifact` (damage, enchantments, trims, custom name and the like). Written at mint, refreshed by the Reconciler and on memory bumps. `SavedDataStorage` uses `RegistryOps` in 26.3 (checked).
  - `seen`: dimension, position, kind (PLAYER, GRAVE, ENTITY, CONTAINER), holder, entity or grave id. Fed by the Reconciler sweep, `ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL` and `AFTER_ENTITY_CHANGE_LEVEL`, item-entity `ENTITY_LOAD`, `MobCarriers`, the `veldar-graves` capture hook ("Hooks" above) and container opens. Only entities cross worlds, so a chest or an ender chest keeps its last holder's world.
  - `retired`: up to 16 old instance UUIDs.
- **`MasterRegistry.recall`** keeps owner, допуск, stage and `issuedTick`; new instance, revision +1, the old instance goes to `retired`, `seen` = the owner. **`MasterService.recall`** mints from the registry plus `mirror` (no Зарубка). Stage, memory, notches and sockets come from the registry and the mirror, never from the old stack.
- **`RecallPurge.strip`** deletes a stack whose instance is retired, at every point of the table above and in the sweep; the holder gets one line. A retired id pushed out after 16 recalls is still an inert twin, reported as in 0.1.8.
- **Delivery:** the place found by check 8 (the selected hotbar slot if empty, so the hammer lands in the hand, else a free slot), checked before inserting (creative `Inventory.add` deletes overflow).
- **Ether:** `ManaService.spend(player, recall.mana)` after delivery; `recall` is not in the `event_reserve` set.
- **JSON** (`power_rules.json`): `recall {min_stage 2, mana 12, cooldown_ticks 2400, thunder_delay_ticks 2, volume 1.5, pitch 1.2, retired_max 16}`; no tier cut (stage 2+).
- **Log line** with owner, last holder, old and new instance. Admins remove a master through the registry, not `/clear`.
- **Module API** ("Hooks" above): `removeStack(obeliskId, instanceUuid)` and the capture hook that reports each master stack put into an obelisk.

### No dupes, crashes, full inventory

- The registry holds one genuine instance per master and switches before the new stack exists. Every older copy (offline file, unloaded chunk, backup) is then a twin: no powers, StrangerGuard refuses use and wear. Purging is tidiness, not safety.
- Nothing is read from the old stack, so nothing grown on it after the last mirror refresh carries over. The genuine count stays one: «powers create no items» holds. Adopting a twin is refused (`ALREADY_ISSUED`).
- Crash between saves: the registry saved alone: the new stack is lost, the owner recalls again. The player file saved alone: his stack is a twin, check 4 ignores twins, he recalls again.
- **Inventory full:** refused at check 8, before anything changes: the registry keeps the old instance, the old stack stays where it lies, no Ether is spent, no cooldown starts. Nothing is ever dropped on the ground.

### Both ends

- **Owner:** `TRIDENT_RETURN`, then `TRIDENT_THUNDER` 2 ticks later, volume 1.5 (about 24 blocks), pitch 1.2; arm swing, `ELECTRIC_SPARK` at the hand, `FLASH` and a ring at the feet in the master's colour.
- **Source, if loaded:** the same crack, rising sparks, a puff in the master's colour; the stack vanishes. Neither end names the other's place.
- **No `LightningBolt`**, not even visual-only (it thunders to the whole world): no fire, damage, mob conversion or effect icon.

### Tests

- Every row of "Where it pulls from": an online thief (inventory, cursor, open menu, ender chest); an offline thief through a real relog (his file untouched, the twin purged on JOIN); an obelisk (loaded and unloaded; an emptied obelisk that does not blacken disappears, a blackening one stays); a Горнило mid-rite (free stop); ground, frame, stand, mob, chest minecart, chest, barrel, dropper, pot; an unloaded chunk; a `/kill`-ed stack.
- Each check of the order above with its line; two masters (admin); another world refused without naming it.
- Full inventory (survival and creative): refused with the line, registry instance unchanged, old stack still in place, no Ether spent, cooldown not started, nothing on the ground; delivery into the empty selected slot; creative overflow not deleted.
- Mirror carry-over: damage, enchantments, trims, memory, notches and sockets equal before and after; nothing grown on the old stack after the last refresh carries over.
- Both crash orders (registry saved alone, player file saved alone).
- The cooldown is kept through death and relog; no tier cut; 12 Ether charged only on success; the remainder line of a stage-2 player ignores `recall`.
- A real V press screenshot (client test) with the action-bar line.

### Size and step

**0.3.15 «Призыв» (0,9):** about 110 min, 4 agents, 1,5M subagent tokens, 3 weekly points (design estimate). Needs the 0.3.2 codec pattern and the `veldar-graves` hook (0.2.7); verify whether grave stacks are editable with the chunk unloaded. Steps 0.3.5-0.3.14 are cited by number across the docs, 0.3.15 only by [ROADMAP.md](../ROADMAP.md) itself, so «Призыв» takes 0.3.15 and «Свод второй игры» moves to 0.3.16. The step order inside a version is refined at its start; «Призыв» must ship in 0.3, because stage 2 arrives there and master items can be taken from obelisks.
