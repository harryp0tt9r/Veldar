# Development notes: Earth Rumble (Гул Земли), shovel

Implementation notes for Claude and developers, split from [powers/earth_rumble.md](../../powers/earth_rumble.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**General.**
- Sizes: Схорон L; Домовина, Радуница, Поминки M; Отпор, Книга, low mound, growth S. One icon per power. Targets go through the shared node `CanAffect`, the H key is the shared node 0.2.
- ROADMAP.md steps: 0.2.7 Схорон (1.5 steps); 0.3.12 Домовина and the pledge (0.85); 0.4.9 Поминки (0.6), Книга (0.25), grave growth; 0.6.6 Радуница and Отпор (0.25). Refinement 1 in 0.4.8, refinement 2 in 0.6.10. If steps run short, Книга and Отпор are cut.
- Схорон is the most dangerous part for trust: a bug that eats a friend's gear is worse than any other, so on failure nothing is deleted. The mixins `Inventory.dropAll()` and `hurtServer` break when the 26.x version changes.

**Схорон.**
- Item owner: `ItemEntity.getOwner()` (verified). Death pile marking: `ServerLivingEntityEvents.ALLOW_DEATH` in the late phase only sets a mark; at the end of the same tick fresh `ItemEntity` within 5 blocks (`age <= 2`) get the attribute `veldar:death_pile` (owner, tick). Fallback: a mixin on `Inventory.dropAll()` (verified: `Player.dropEquipment` calls it, inside `createItemStackToDrop(stack, true, false)`).
- `GraveData extends SavedData`: the record and the stacks with their owners, written before the entities are removed.
- Block `veldar:grave` on the vanilla rooted dirt model: blast resistance 3600000, piston BLOCK, not replaceable, does not burn, in `#minecraft:wither_immune`, not in `enderman_holdable`; no loot table, `getDestroyProgress` = 0 for others, opening in `playerWillDestroy`.
- The block vanished by any means (`affectNeighborsAfterRemoval`, `/setblock`, `/fill`, failure): the record stays, the stacks spill out on the spot; reconciliation once a minute and on chunk load. The pile lies for 10 minutes via `setExtendedLifetime()` (`ItemEntity.age` is private, the method sets -6000; verified in bytecode). Log of records, admin command "open someone else's grave".
- Amulets in the virtual slot drop as an ordinary item, the grave catches them on its own (on Trinkets `drop_rule: keep` is needed).
- Game tests: death in lava, in the void, from an explosion; two per tick; `keepInventory`; mixed grave; TNT, creeper, piston, water, fire, enderman, Wither, `/setblock`, `/fill`; server crash during writing.

**Домовина.** Death interception by a mixin on `Inventory.dropAll()`: items are written to `GraveData` before they become entities (collecting at the end of the tick is dangerous here: in lava items may burn earlier, to check). With `keepInventory` it stays silent. `ManaService.lock(uuid, key, amount)`: pledge of reserve shares, released when the домовина has fired or collapsed. Consent by sneaking and a channel (`ChannelService`): the price at the start, refund on interruption. Tests: the digger does not open a friend's домовина; the owner takes everything; pledge 15% and 25%, not less than 3.

**Радуница and Отпор.** Passive in `PassiveService`; absorption via the damage mixin M3 (`hurtServer`, subtracting from `amount`), because `ALLOW_DAMAGE` can only cancel. Allowlist: mob, mob projectile, explosion not from a player, fall, and damage of at least 3; everything else, including fire tags and periodic damage, passes by. Test: burning for 5 s spends no огонёк and no запал. Отпор: after absorption `LivingEntity.knockback(double, double, double, DamageSource, float)` (exists per javap; the meaning of the parameters in order is not verified, verify by bytecode or by a test). Tests: a zombie is thrown back by at least 2 blocks; a boss, a villager and a guard golem are not.

**Поминки and Книга.**
- Поминки: in `GraveData` an origin mark `DEATH` and the set `waked`; `UseBlockCallback` on a mound while sneaking; `veldar:mana_growth` next to `ManaState`, hook `ManaReserve.addPermanent(player, "wake", 1, cap)`. Tests: +1 to each, the candle burned out; refusal the second time within a day, for one's own схорон, for a death caused by a player, for the fallen player; cap +4; interruption (the candle is intact); server crash in the middle of the rite (no partial award).
- Книга: query in `GraveData` by digger, the result goes into the shovel component `veldar:graves` once a minute; огоньки via `sendParticles` to one player once a second, only with the shovel in hand. Test: the list is correct after burying, opening and expiry; a stranger gets no coordinates.
- Refinements carry the `adds` list in the data; a refinement works only if the item stage is not lower than the required one.

**Balance by запал.** Price of Схорон: 27 stacks - 6, 45 - 9, 54 - 10; at stage 1 exactly 27, because a death pile can be up to 41 stacks. Two домовины (40% of the reserve): for an average player (49) the pledge is 8 + 13, free 28; for a late one (97) 15 + 25, free 57. Pace: Схорон for 12 stacks (3 запал) for an early (24), average (49) and late (97) player 8 / 16 / 32 times in a row, then once per 25 / 15 / 7 s; Домовина (9) 5 and 10 times for the average and late player, once per 60 s; Радуница for the late player up to 0.4 запал per second with an income of 0.41 (in a two-minute fight it absorbs 12 hits out of 60).

### Settings

Common switches: [../MANA_CORE.md](../../MANA_CORE.md), section "Common JSON settings". Гул Земли keys:
- The stage table (stacks, graves, expiry, radii of Домовина, Поминки and Книга, up to 6 lines in the tooltip) lives in the master data.
- Схорон: radius 4, lock 5 s, pile after a kill by a player 60 s, opening 3 s. Домовина: 60 s (45 s with tier 2), up to 15 minutes, pledge 15% / 25%, not less than 3, not higher than 40%. Радуница: damage from 3 to 6, return 20 s, запал not below 10%. Отпор: 2-3 blocks, no knockback when the shooter is farther than 6 blocks. Поминки: 10 s, radius 3, +1, total +4. Refinement numbers are approximate, the exact ones are set by the power.
- `candle.extend_items`.
