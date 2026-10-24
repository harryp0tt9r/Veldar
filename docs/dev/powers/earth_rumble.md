# Development notes: Earth Rumble (Гул Земли), shovel

Implementation notes for Claude and developers, split from [powers/earth_rumble.md](../../powers/earth_rumble.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**General.**
- The obelisk layer is not part of this card. The «обелиск смертника» after every death comes from our module `veldar-graves` (a fork of Universal Graves). The block, the states, the drain, the hooks and events, the config preset and the shared tests live in one place: [../MASTER_POWERS.md](../MASTER_POWERS.md), «Death graves (veldar-graves, the obelisk)». The corruption engine (the two blackened blocks, the flower, the records) lives in the main mod, package `dev.veldar.grave`, same place. This card only uses them: Ров and Обкоп call the corruption service, Поминки reads the module record, the drain tick skips the shovel owner, Западня reuses Ров's column checks and adds its own ком projectile and timed block store.
- State it plainly: no obelisk storage of its own, no mover, no deposit, no `ManaService.lock`. The shovel moves no obelisk; Гул contains the corruption, flowers lower the obelisk power.
- Sizes and steps ([ROADMAP.md](../../ROADMAP.md) holds the live plan):
  - Ров 0,35 in step 0.2.10, built on `BlockBreaker` (the step is 2,0 with the 3x3 below);
  - «могильщик» is a rider in the drain of step 0.2.7 (0,15, part of the drain);
  - копание 3x3 0,4 in 0.2.10 on `BlockBreaker`;
  - Западня 0,8 in 0.3.12 (the thrown ком entity, the kill and damage lists, the refund path, the timed block store with chunk save, the lift; fallback 0,7, see below);
  - Обкоп 0,2 in 0.3.14 (ring, gaps, fence veto in the spread engine beside the Hearth-zone veto);
  - Поминки 0,3 in 0.4.9;
  - Радуница and Отпор 0,25 in 0.6.6.
  - Refinement 1 in 0.4.8, refinement 2 in 0.6.10. One icon per power. Targets go through the shared node `CanAffect`, the H key is the shared node 0.2. If steps run short, Отпор is cut.
- A bug that eats a friend's gear is worse than any other, but this card never touches an obelisk's contents; its worst failures are a trench in the wrong place, a pit that never closes and a collapse that hits a villager or a pet, so every block removal goes through `mayInteract` and the skip list, and the pit store is written before the first block moves. The `hurtServer` mixin breaks when the 26.x version changes.

**Ров (X, step 0.2.10, 0,35 on `BlockBreaker`).**
- Checks, in order: shovel in the main hand; combat hours; the aim ray (range 6) hits a ground block, else refusal; the first column is cuttable, else refusal; from 0.3 the remainder rule («Ров: оставь эфир на Обкоп (нужно 8)»); price 3 and lock 160 ticks. Any refusal spends nothing and starts no lock.
- Geometry: the facing is snapped to an axis; 8 columns (`length`), each 2 wide (the aimed column and its right neighbour) and 2 deep (top ground block and the one below); the surface is followed up or down by at most `follow 3`. A scheduled job cuts one column per tick; the job is transient (a restart mid-cut leaves a shorter trench, nothing else).
- Cuts: blocks the shovel is effective on (dirt family, sand, gravel, clay, snow, mud) and «Чёрная земля». Earth drops as items. Wear 8 per use.
- Skip list (the cut ends at the first such column, the line «Ров: камень, 5 из 8» names the reason and the count): stone and «Чёрный камень», fluids, ores, logs, crafted blocks, block entities, farmland, paths, any obelisk block, the Hearth zone (24 blocks of the lit Последний Очаг), the Оберег zone, claimed blocks (`ServerLevel.mayInteract`).
- Entities: the cut stops 2 blocks before a player, villager, trader or tamed pet. No damage to anyone. Mobs that fall in are untouched.
- From 0.3: cutting «Чёрная земля» removes the block and its record through the corruption service (`restore(pos, cause, lowersPower)` with `lowersPower false`; power unchanged); columns within `fence_reach 24` of a ROOTED obelisk join its fence (`fence(obelisk).add(columns)`).
- Particles and sound: slate dust (0x5C6B7A) down the line, the crumble of rooted dirt; ring at the feet, sound within 24 blocks.

**Обкоп (X sneaking, step 0.3.14, 0,2).**
- Checks, in order: shovel in the main hand; combat hours; an obelisk within `reach 16` (the module query), else «Обкоп: рядом нет обелиска.»; the nearest obelisk is ROOTED or MEMORIAL (the corruption state; FRESH and OPEN never blacken), else «Обкоп: обелиск Вани не чернит землю.»; not MEMORIAL, i.e. power above 0 («Обкоп: у обелиска нет силы.»); the fence is not already closed, `isContained(obelisk)` («Обкоп: обелиск уже обкопан.»); price 8 and cooldown 1200 ticks (tier 2: 900). A refusal spends nothing.
- Geometry: a closed square ring at Chebyshev distance R and R+1 from the obelisk base, 2 deep, R = farthest blackened block + 3, clamped to `r_min 4` .. `r_max 12`. The farthest block comes from the records, not from a world scan. Closed corners are the point: a diagonal run cannot leak.
- Execution: a job that spreads the ring over `dig_ticks 60` (3 s) and takes its block changes from the level budget (64 per tick, all jobs together; R 12 is about 400 blocks, 7 per tick). Every block goes through `mayInteract`; ring blocks vanish with the crumble effect and no drops (no 400-item flood, no stone shortcut). Cuts shovel blocks and both blackened blocks, stone included, so a cave obelisk can be ringed.
- Gaps: the same skip list as Ров. A skipped column is a gap: the line «Обкоп: разрыв, 7 клеток» and slate motes on those cells for 60 s. A later Ров or any tool closes a gap.
- Fence: every ring column, dug or skipped, goes into `fence(obelisk).add(columns)`; the spread engine vetoes a fence column while the obelisk lives, whatever lies in it, next to its Hearth-zone and Оберег-zone vetoes. So the ring holds on slopes (the slope leak of a hand trench, see MASTER_POWERS) and a refilled ditch stays closed. `isContained(obelisk)` turns true after 5 working minutes without a valid candidate; `/veldar obelisk status` shows «обкопан». Power, drain and the spawn bonus are untouched.
- Sound and particles: the dust square closes round the obelisk with a low thud; sound within 24 blocks.

**Могильщик (passive rider, step 0.2.7, free).**
- The drain tick of the module skips a player whose main-hand stack is his Гул Земли master shovel; the off hand does not count. No `ManaService` call, no icon, no refusal line.

**Копание 3x3 (passive rider, step 0.2.10 on `BlockBreaker`, 0,4).**
- The plane is chosen by the hit face; only blocks the shovel is effective on (dirt, sand, gravel, clay, snow, soul sand, mud and similar) and «Чёрная земля»; every extra block goes through `ServerLevel.mayInteract`, so claimed blocks are never broken, and an obelisk block is skipped explicitly; durability -1 per extra block; extra blocks drop as normal. Crouching: one block, free.
- A blackened block broken this way is dug out: the record is removed through the corruption service, power unchanged.
- Drop: `ManaService.drip(player, power, "dig3x3")`, once per swing and only when 2 or more extra blocks actually break (`min_extra 2`), share 0.006. When `drip` returns «вполсилы» (below the line), one block per swing. Creative and spectator pay nothing. Quiet: no Ищейка call.
- First drop into «вполсилы» per real hour: one action-bar line «Копание 3x3: ниже черты, вполсилы».

**Западня (H, step 0.3.12, 0,8). Power id `pitfall`.** Rules and numbers: [../../powers/earth_rumble.md](../../powers/earth_rumble.md), «Ступень 2».
- Throw checks, in order: shovel in the main hand; combat hours; cooldown; Ether (`mana 14`). No target is needed. Mana and cooldown (`cooldown 3000`, `cooldown_tier2 2240`) are charged at the throw; wear is not.
- Projectile: entity `veldar:earth_clod`, a thrown-item entity launched from the shovel (speed 1.5, gravity 0.03, max lifetime 40 ticks, `range 24` measured from the throw point). `canHitEntity` is false for players, villagers, traders, tamed animals, animals and golems (it passes through them); every other entity stops it, bosses and the Warden included (their columns stay solid, see below). A block or a hit mob is the impact; a ком that ends in the air (range or lifetime) crumbles as below.
- Impact: the centre is the hit block's column, or the column under the hit mob. Zone = 21 columns (5x5 minus corners) round it. Checks: any player (thrower included) inside the zone AABB inflated by `player_margin 2`; no sinkable column in the zone (rules below); the Hearth and Оберег zones and claims go through the same per-column check. Any failure is the **crumble**: the Ether comes back (capped by the reserve), the cooldown is cut to `refund_cooldown 200` ticks, the line «Западня: ком рассыпался, эфир вернулся.», no wear, no pit, no damage.
- Sinkable column: the top 3 blocks all in `#veldar:pitfall_soft` (dirt family, sand, gravel, clay, snow block, mud, soul sand, soul soil); above them air, a replaceable plant or a snow layer (stored with the column); nothing placed on top (torch, carpet, rail, sign, crop: solid); none of Ров's stops (the shared column check from 0.2.10: `mayInteract`, Hearth and Оберег zones, any obelisk block, block entities, farmland, paths, fluids); not `veldar:blackened_earth` or `veldar:blackened_stone`. Columns under villagers, traders, pets, animals, golems, bosses and the Warden, and `npc_margin 1` round them, stay solid.
- Timeline: tick 0 the impact ring of slate dust (the ком leaves a 0x5C6B7A trail in flight); at `delay_ticks 10` the store record is written, then the mob list of the zone is taken, then the columns go down 3 blocks (no drops) and the collapse hits are dealt; hold `hold_ticks 240`; close in `close_ticks 20` from the bottom layer up: each cell holding air, liquid or a replaceable plant gets its stored state back and every entity whose box meets the cell (mobs, items, XP orbs, a player) is moved up onto it; a cell with a placed block is skipped and its stored state discarded with no drop.
- Collapse damage (one hit per mob, mobs on dropping columns only). Lists are data: `#veldar:pitfall_kills` = zombie, zombie_villager, husk, drowned (on land), skeleton, stray, bogged, creeper, spider, cave_spider, silverfish, endermite (zombified piglin is not in it); `#veldar:pitfall_resists` = witch, the illagers, ravager, enderman, piglin, piglin_brute, hoglin, zoglin, wither_skeleton, blaze (on the ground) and the strengthened («чуткие») forms of every mob, ordinary ones included; bosses and the Warden by the existing `#veldar:bosses`. Rules:
  - kills tag: killed at once through `hurtServer` with the damage type `veldar:pitfall` (own type, attacker = the thrower, so loot and XP credit the player) and a lethal amount; never `discard`; a creeper first gets its fuse switched off, so it dies without an explosion; fall distance is reset after the drop (the collapse replaces fall damage);
  - resists tag: `damage 10` through the same source, then held for `hold_ticks`;
  - a hostile mob in neither tag (`CanAffect.isEnemy`, not a boss) is treated as in `pitfall_resists`: the fail-safe is a held mob, never a surprise kill;
  - everything else (bosses, Warden, non-enemies) is not hit and its column is not sinkable (see above).
- Player guard while open: each tick, a player whose box meets an open column makes that column and its 8 neighbours close over `player_lift_ticks 10`, lifting him. No player is ever held or hit.
- Timed block store (new, reusable): a persistent chunk attachment `veldar:pit` per chunk with (pit id, pos, stored state, close game time), written before the first block moves so it saves with the chunk itself. On `ServerChunkEvents.CHUNK_LOAD` any record past its close time restores inside the shared level budget (64 block changes per tick with the corruption engine). After an unload or a crash the pit closes on the next load. Step 0.3.14 can reuse it for the «Чёрная земля» revert jobs (about -0,1, not applied).
- Reused from 0.2.10: Ров's column checks and its one-column-per-tick runner.
- Wear: `hurtAndBreak(20)` when a pit opens, never on a crumble.
- Effects: ring and rim particles and the ком trail in 0x5C6B7A; the drop: deep thud plus the rooted-dirt break sound at volume 1.5 (about 24 blocks); rim dust every 10 ticks while open; low thud on close. Action bar «Западня: погибли N, в яме M» (killed by the collapse and mobs left in the pit, counted one tick after the drop; at most 55 characters).
- Amulet: `forge: false`. The Амулет возобновления does not repeat it.
- Size: 0.3.12 is 0,8: M 0,6 for the timed block store with chunk save and the lift, +0,2 for the ком projectile entity, the kill and damage lists and the refund path. Fallback 0,7: no smooth lift, entities on a returning column are set on top of it in one step.
- State plainly: no placement node, no earth from the pack, no `forge: true`, no node shared with Засыпь, no aim ray and no enemy requirement.
- Поминки (below) belong to stage 2 as well.

**Радуница and Отпор (step 0.6.6, 0,25).**
- Passive in `PassiveService`. Two lights always: two transient timers per wearer (ready or returning), reset to ready on login; nothing is saved.
- Absorption via the damage mixin M3 on the damage helpers `getDamageAfterArmorAbsorb` / `getDamageAfterMagicAbsorb` (`LivingEntityMixin`, 0.2.4: the after-armor amount exists only there in 26.3), subtracting from the amount, because `ALLOW_DAMAGE` can only cancel. Allowlist: mob, mob projectile, explosion not from a player, fall, and a single hit of at least `min 3`; absorbs up to `max 6`, the rest passes. Everything else, including fire tags and periodic damage, passes by. No Эфир (4 per absorbed hit): no take, the sign blinks. Test: burning for 5 s spends no light and no Эфир.
- Self only; friends are Заслон's job.
- Отпор: after absorption `LivingEntity.knockback(double, double, double, DamageSource, float)` (exists per javap; the meaning of the parameters in order is not verified, verify by bytecode or by a test), 2-3 blocks. Never players, bosses, villagers, pets, golems; no throw for a shooter beyond `shooter_max 6`, a fall or an explosion.
- Seen: two pale lights round the head (particles, everyone sees them), flash and chime on a take, sign «Огоньки: 2/2».

**Поминки (step 0.4.9, 0,3).**
- `UseBlockCallback` on the obelisk block, and the module record (killer-is-player flag, state). The rite works at any standing obelisk of a non-PvP death: FRESH, OPEN, ROOTED or MEMORIAL. The obelisk must stand during the 10 s of the rite: the module's `REMOVED` event (broken, admin, or emptied by anyone) breaks the rite (no polling).
- While the rite runs, the drain tick skips everyone within 3 blocks of that obelisk. Anti-farm marks (which grave was waked, once per real day per person) live in a small SavedData. `veldar:mana_growth` next to `ManaState`, hook `ManaReserve.addPermanent(player, "wake", 1, cap)`.
- Refinements carry the `adds` list in the data; a refinement works only if the item stage is not lower than the required one.

**Amulets (0.7).** They go into the obelisk with the ordinary items; the module's inventory mask if the slot lives outside `Inventory` (see the shared obelisk layer).

**Copies (0.7).** Pair: «Малый ров» (length 4, lock 400 ticks, mana 4, no Обкоп). Triple: «Малая западня» (H, the ком flies 12 blocks, 3x3 with corners, depth 2, hold 160 ticks, damage 4 to every enemy on a dropping column, the kills tag off, cooldown 4800 ticks, mana 15; the third socket of a netherite item). Радуница is not copied. Same pit, cut and projectile nodes, smaller JSON values.

**Tests of this card.**
- Ров: a flat trench of 8 x 2 x 2; follows a slope up and down by 3; stops at stone, «Чёрный камень», fluid, ore, logs, a crafted block, a block entity, farmland, a path, an obelisk, the Hearth zone, the Оберег zone and a claimed block, each with the line and the count; stops 2 blocks before a player, villager, trader and pet; no damage; refusals (no ground in aim, uncuttable first column, combat hours, remainder rule from 0.3) spend nothing and leave no lock; wear 8; from 0.3 a cut through «Чёрная земля» removes records and leaves power unchanged; columns within 24 blocks of a ROOTED obelisk join its fence; blackening cannot cross a flat 2 x 2 trench.
- Обкоп: ring geometry for R 4, 8, 12 (corners closed); R from the farthest blackened block + 3; refusals (no obelisk within 16, the nearest obelisk FRESH or OPEN with «не чернит землю», MEMORIAL, already contained), none spends; a skipped column leaves a gap with the line and motes for 60 s, a tool or a Ров closes it; ring on a slope stops the spread, and refilling the ditch does not break it (fence); a cave obelisk is ringed through stone; no drops; the work fits the level budget; `isContained` after 5 working minutes; `/veldar obelisk status` shows «обкопан»; power, drain and spawn bonus unchanged.
- Могильщик: no drain with the shovel in the main hand, drain with it in the off hand or the bag; 3x3 never breaks an obelisk.
- 3x3: never breaks a standing obelisk; digs out «Чёрная земля» with its record; below the line one block per swing; crouching one block free; no drop with fewer than 2 extra blocks; Амулет накопления does not pay the drop.
- Западня: the pit sinks and closes, every block back exactly, nothing dropped; items and XP inside are lifted out; the kill list (every entry, a creeper without an explosion, a baby zombie, a drowned on land), each kill credited to the thrower with loot and XP; the resist list: a witch, an enderman, a чуткий zombie take 10 and are held 12 s; a boss and the Warden are not hit and their column stays solid; the ком passes through a villager, a trader, a pet, an animal, a golem and a player; the ком stops on a hostile mob and centres the pit under it; a throw with no enemy in the zone opens a pit; no fall damage added; the crumble (refund on stone, with a player within 2 blocks including the thrower, in a Hearth zone, in a claim, at the end of the range): Ether back, cooldown 10 s, the line, no wear; the line «погибли N, в яме M» matches the counts and fits 55 characters; a player who walks into an open pit is lifted within 10 ticks; a villager's column and its neighbours stay solid; black earth, black stone, an obelisk, a claimed column and a column with a torch on top stay solid; a placed block in a cell at close is kept and the stored state discarded; chunk unload mid-pit and a server restart mid-hold close the pit on load; combat hours silent; wear 20 only when a pit opens; the Амулет возобновления does not repeat it; the copy kills nobody outright and deals 4.
- Радуница: two lights; a third hit within 20 s passes; a zombie hit absorbed up to 6, the rest passes; hits under 3 pass; fire, lava, poison, thorns, wither, player hits, void, `/kill`, hunger pass; no Эфир gives no take; a zombie is thrown back by at least 2 blocks; a boss, a villager, a pet and a guard golem are not; no throw for a shooter beyond 6, a fall or an explosion.
- Поминки: +1 to each, the candle burned out; works at a FRESH, an OPEN, a ROOTED and a MEMORIAL obelisk of a non-PvP death; refusal the second time within a day, for a death caused by a player, for the fallen player; cap +4; the `REMOVED` event (also an obelisk emptied by anyone mid-rite) or an interruption keeps the candle intact; server crash in the middle of the rite (no partial award).

**Balance by эфир.** The numbers are in [../../powers/earth_rumble.md](../../powers/earth_rumble.md), «Эфир и твари». What binds, with r = 0,05 + 0,003 x reserve:
- Ров 3: Ether binds at 24 and 49 (8 and 16 in a row, then one per 25 s and 15 s); with Второе дыхание at 97 the lock binds (3 / 0,409 = 7,3 s < 8 s).
- Обкоп 8: from reserve 38 the cooldown binds (8 / 0,164 = 49 s < 60 s).
- Западня 14: the cooldown binds (14 / 0,164 = 85 s < 150 s; at 49: 71 s; at 72 with Второе дыхание: 44 s; the tier 2 cooldown of 112 s still binds).
- Радуница 4: worst case 0,4/s against an income of 0,32 at 72.
- Копание 3x3: 0.6% of the reserve per qualifying swing (0.14 at reserve 24); three swings per second nonstop reach the line in about a minute.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Obelisk and corruption keys (`obelisk.*`, `corruption.*`, `flower.*`) live in one place: [../MASTER_POWERS.md](../MASTER_POWERS.md), «Config preset». Гул Земли keys:
- The stage table (reach of Ров, Обкоп and Западня, Поминки, up to 6 lines in the tooltip) lives in the master data.
- `rov {range 6, length 8, width 2, depth 2, follow 3, lock 160, mana 3, wear 8, fence_reach 24}`; refinement 1: `rov.length 12`.
- `obkop {reach 16, mana 8, cooldown 1200, cooldown_tier2 900, r_min 4, r_max 12, margin 3, dig_ticks 60}` (cooldown in ticks).
- `pitfall {range 24, clod_speed 1.5, clod_gravity 0.03, clod_ticks 40, size 5, corners false, depth 3, delay_ticks 10, hold_ticks 240, close_ticks 20, mana 14, cooldown 3000, cooldown_tier2 2240, refund_cooldown 200, damage 10, wear 20, player_margin 2, npc_margin 1, player_lift_ticks 10, volume 1.5}` (cooldown in ticks); entity `veldar:earth_clod`; damage type `veldar:pitfall`; tags `#veldar:pitfall_soft`, `#veldar:pitfall_kills`, `#veldar:pitfall_resists` (the kill and damage lists are data, defaults in the Russian card), bosses and the Warden by `#veldar:bosses`; `forge: false`. Copy: `pitfall_small {range 12, size 3, corners true, depth 2, hold_ticks 160, damage 4, kills false, cooldown 4800, mana 15}`.
- `radunitsa {lights 2, min 3, max 6, return_ticks 400, mana 4}`; refinement 2: `radunitsa.return_ticks 280`.
- `otpor {min 2, max 3, shooter_max 6}`.
- `dig3x3 {share 0.006, min_extra 2}`; the drop goes through the core `drip`.
- Поминки: 10 s, radius 3, +1, total +4. Refinement numbers are approximate, the exact ones are set by the power.
