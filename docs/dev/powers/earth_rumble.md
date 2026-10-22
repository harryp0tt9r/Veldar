# Development notes: Earth Rumble (Гул Земли), shovel

Implementation notes for Claude and developers, split from [powers/earth_rumble.md](../../powers/earth_rumble.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**General.**
- The obelisk layer is not part of this card. The «обелиск смертника» after every death comes from our module `veldar-graves` (a fork of Universal Graves); the licence, the block, the drain, the crumble, the hooks, the config preset, the risks and the shared tests live in one place: [../MASTER_POWERS.md](../MASTER_POWERS.md), «Death graves (veldar-graves, the obelisk)». This card only uses them.
- No obelisk storage of its own: no saved records, no `Inventory.dropAll` mixin, no death-pile marking, no `setExtendedLifetime` piles. Схорон stores no items, it only moves an obelisk with its contents.
- Sizes and steps (ROADMAP.md): Схорон S-M 0.4 and the «могильщик» rider in 0.2.7 (the rider is part of the drain, 0.15); копание 3x3 S-M 0.4 in 0.2.10; Домовина M 0.6 in 0.3.12 (with `DomovinaData`, the pledge, the consent channel and the spot hook); Поминки S 0.3 in 0.4.9; Радуница and Отпор 0.25 in 0.6.6. Refinement 1 in 0.4.8, refinement 2 in 0.6.10. One icon per power. Targets go through the shared node `CanAffect`, the H key is the shared node 0.2. If steps run short, Отпор is cut.
- A bug that eats a friend's gear is worse than any other: the mover moves an obelisk with its contents or does nothing. On failure nothing moves and the player reads one line. The `hurtServer` mixin breaks when the 26.x version changes.

**Схорон (X, step 0.2.7, S-M 0.4).**
- Find the nearest standing obelisk within 4 blocks (the module's registry, filtered by world and distance); yours or a friend's.
- Checks, in order: shovel in hand; combat hours; an obelisk within 4 blocks; it is not a PvP death (killer-is-player flag in the obelisk record); the owner has a respawn point (bed or respawn anchor, any dimension; read from the live player, or from his saved player data when offline; the bed or anchor block must still exist, verify against 26.3), else the line «У Вани нет кровати: Схорону некуда нести.»; a free spot within 8 blocks of that point, in the point's world; price 6 and cooldown 60 s (tier 2: 45 s). Any refusal spends nothing and starts no cooldown. The Hearth plays no part.
- Move: `ObeliskMover.move(obelisk, target)` ticket-loads the target chunk and places the obelisk there with the same record. Contents (master items included), XP, owner and the creation time stay as they were, so the 30-minute timer keeps running. One obelisk per press.
- Messages: the owner «Катя отнесла твои вещи к твоей кровати» (the same line for an anchor), witnesses within 24 blocks «Катя схоронила вещи Вани». Particles: clods and a slate ring at the old spot, a short column of earth dust at the new one, Гул's sound.
- Свеча follows a moved obelisk (the module's `MOVED` event); at the owner's bed the thread ends with «вещи Вани у его кровати».

**Могильщик (passive rider, step 0.2.7, free).**
- The drain tick of the module skips a player whose main-hand stack is his Гул Земли master shovel; the off hand does not count. No `ManaService` call, no icon, no refusal line.

**Копание 3x3 (passive rider, step 0.2.10 on `BlockBreaker`, S-M 0.4).**
- The plane is chosen by the hit face; only blocks the shovel is effective on (dirt, sand, gravel, clay, snow, soul sand, mud and similar); every extra block goes through `ServerLevel.mayInteract`, so claimed blocks are never broken, and an obelisk block is skipped explicitly; durability -1 per extra block; extra blocks drop as normal. Crouching: one block, free.
- Drop: `ManaService.drip(ctx, "dig3x3")`, once per swing and only when 2 or more extra blocks actually break (`min_extra 2`), share 0.006. When `drip` returns «вполсилы» (below the line), one block per swing. Creative and spectator pay nothing. Quiet: no Ищейка call.
- First drop into «вполсилы» per real hour: one action-bar line «Копание 3x3: ниже черты, вполсилы».

**Домовина (H, step 0.3.12, M 0.6).**
- `DomovinaData extends SavedData`: owner, digger, world, pos, expiry, pledge. `ManaService.lock(uuid, key, amount)` holds the pledge (15% of the digger's reserve, 25% for an ally, not less than 3, all pledges not higher than 40%); it is released when the домовина fires or collapses and is recalculated on login from `DomovinaData`. Consent by sneaking 1.5 s and a channel (`ChannelService`): the price at the start, refund on interruption. One per person, at most two per digger, not in combat hours. Stands 36000 ticks (30 minutes).
- On the owner's death (not by a player, same world, any distance): the module asks the `CHOOSE_SPOT` hook before placing the obelisk, and Домовина answers with its position (the module does the safe-spot search around it), so the obelisk is raised in the домовина at once with everything inside. That obelisk follows the general rule: 30 minutes owner only, then it crumbles and the items fall out at the домовина. The fired домовина is spent and the pledge returns; one not fired in 30 minutes collapses and the pledge returns. A death by a player's hand is not taken (the hook answers nothing).
- The mark is particles only (a pale mound with a cross); no block is placed. Sign «Домовина» with a timer; on respawn «Твои вещи в домовине: ЮЗ, 41»; witnesses «Ваня упал: вещи ушли в землю».

**Радуница and Отпор.** Passive in `PassiveService`; orbs read `DomovinaData` (one orb per standing домовина of the wearer, one dug for an ally counts, at most 2; refinement 2 gives one orb without a домовина); absorption via the damage mixin M3 (`hurtServer`, subtracting from `amount`), because `ALLOW_DAMAGE` can only cancel. Allowlist: mob, mob projectile, explosion not from a player, fall, and damage of at least 3; everything else, including fire tags and periodic damage, passes by. Test: burning for 5 s spends no огонёк and no эфир. Отпор: after absorption `LivingEntity.knockback(double, double, double, DamageSource, float)` (exists per javap; the meaning of the parameters in order is not verified, verify by bytecode or by a test). Tests: a zombie is thrown back by at least 2 blocks; a boss, a villager and a guard golem are not.

**Поминки.**
- `UseBlockCallback` on the obelisk block and the obelisk record (killer-is-player flag); the obelisk must stand during the 10 s of the rite (the module's `REMOVED` event breaks the rite, no polling). While the rite runs, the drain tick skips everyone within 3 blocks of that obelisk. Anti-farm marks (which grave was waked, once per real day per person) live in a small SavedData. `veldar:mana_growth` next to `ManaState`, hook `ManaReserve.addPermanent(player, "wake", 1, cap)`.
- Tests: +1 to each, the candle burned out; refusal the second time within a day, for a death caused by a player, for the fallen player; cap +4; interruption (the candle is intact); server crash in the middle of the rite (no partial award).
- Refinements carry the `adds` list in the data; a refinement works only if the item stage is not lower than the required one.

**Amulets (0.7).** They go into the obelisk with the ordinary items; the module's inventory mask if the slot lives outside `Inventory` (see the shared obelisk layer).

**Tests of this card.**
- Схорон moves the obelisk with its contents and keeps the creation time (the timer is not reset); it works for the owner's own obelisk and a friend's; it carries the obelisk to the bed's or anchor's world; it refuses a player-kill obelisk, no respawn point (the line, no spend, no cooldown), no obelisk within 4 blocks, combat hours; a move into an unloaded chunk is ticket-loaded.
- Могильщик: no drain with the shovel in the main hand, drain with it in the off hand or the bag; 3x3 never breaks an obelisk.
- 3x3 never breaks a standing obelisk; below the line one block per swing; crouching one block free; no drop with fewer than 2 extra blocks; Амулет накопления does not pay the drop.
- Домовина takes a death at any distance in the same world and the obelisk stands in it; that obelisk crumbles after 30 minutes and the items fall out at the домовина; refuses a player kill; the домовина collapses after 30 minutes and returns the pledge; a fired one returns the pledge; pledge 15% and 25%, not less than 3, total not above 40%.
- Поминки refusals as listed above.

**Balance by эфир.** Схорон 6 flat: 4 / 8 / 16 in a row for an early (24), average (49) and late (97) player, then once per 60 s (the cooldown holds, not эфир). Домовина (9) 5 and 10 times in a row for the average and late player, once per 60 s. Two домовины (40% of the reserve): for an average player (49) the pledge is 8 + 13, free 28; for a late one (97) 15 + 25, free 57. Копание 3x3: 0.6% of the reserve per qualifying swing (0.14 at reserve 24); three swings per second nonstop reach the line in about a minute. Радуница for the late player up to 0.4 эфир per second with an income of 0.41 (in a two-minute fight it absorbs 12 hits out of 60).

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Гул Земли keys:
- The stage table (radii of Схорон and Домовина, expiry, Поминки, up to 6 lines in the tooltip) lives in the master data.
- `skhoron {radius 4, bed_radius 8, mana 6, cooldown 1200, cooldown_tier2 900}` (cooldown in ticks; `bed_radius` is measured from the owner's respawn point).
- `dig3x3 {share 0.006, min_extra 2}`; the drop goes through the core `drip`.
- `domovina {ticks 36000, pledge_self 0.15, pledge_ally 0.25, min 3, cap 0.40}`; refinement 1: `pledge_self 0.10, pledge_ally 0.20`.
- Радуница: damage from 3 to 6, return 20 s, эфир not below 10%. Отпор: 2-3 blocks, no knockback when the shooter is farther than 6 blocks. Поминки: 10 s, radius 3, +1, total +4. Refinement numbers are approximate, the exact ones are set by the power.
