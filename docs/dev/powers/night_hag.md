# Development notes: Night Hag (Ночница), helmet

Implementation notes for Claude and developers, split from [powers/night_hag.md](../../powers/night_hag.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to implement

**Обход** (step 0.2.12 together with Гон, 1.0 step; size S-M, 1 sign). Cut first, together with Гон and the mana accounting (they move to 0.3, minus 1.25 steps), if steps 0.2.1-0.2.7 cost more than 9 steps (about 23 million tokens).
- Pressing `PowerKey.X` with an empty hand. There is no vanilla Glowing: the marks are custom, visible only to the wearer. `ObhodService` keeps a session in memory for 120 ticks; every 5 ticks `level.getEntitiesOfClass(Mob.class, box, filter)`, the filter is `CanAffect.isEnemy`, not a boss (`#veldar:bosses`), not the Warden.
- The mark: `ServerLevel.sendParticles(ServerPlayer, T, boolean, boolean, x, y, z, count, dx, dy, dz, speed)` with `DustParticleOptions(0xB9C6F2, 1.0f)`. Both signatures were verified with javap on 26.3.
- Cost and lock: `ManaService.cost(ctx)` and `CooldownService`; the lock is not drawn in the row. There is no block.

**Право караула** (step 0.2.12; size S).
- Право караула and Бессонная work only in the Overworld: in the Nether and the End the bed explodes, so there is nowhere to sleep.
- `EntitySleepEvents.ALLOW_NEARBY_MONSTERS` (verified): if an awake player in a helmet is within 24 blocks of the sleeper, sleep is allowed. A sweep over the sleeping players once every 20 ticks (`PlayerLookup.around`).
- The mixin `SleepStatus.update` (a wrapper around the `isSpectator` call, verified in the bytecode) is deferred until playtesting. Without it the night is skipped if `playersSleepingPercentage` on the server is at most 50 (record this in the server README and in `CHECKLIST`).
- The helmet gives no light: natural spawning is impossible closer than 24 blocks to any player (`NaturalSpawner.isRightDistanceToPlayerAndSpawnPoint`, the constant 576 = 24 squared, verified in the bytecode).

**Бессонная** (step 0.3.7; size S, 0.25 step; if 0.3 grows, it moves to 0.4). Once every 20 s the "time since last rest" counter is set to 0: phantoms read `Stats.CUSTOM` / `Stats.TIME_SINCE_REST` via `ServerStatsCounter.getValue`, and `ServerStatsCounter.setValue(Player, Stat, int)` exists (javap). Obtaining the `Stat` object via `StatType.get` is not verified.

**Калитка** (step 0.3.7 together with Бессонная, 1.1 steps; size M, 2 signs).
- A mixin on the return value of `LivingEntity.getVisibilityPercent(ServerLevel, Entity)`: it is read by `TargetingConditions.test`, where the range is at least 2 blocks (verified). Отсвет multiplies it by 2.
- At the start `Mob.setTarget(null)`, and for mobs with a brain (piglins, hoglins) also erasing the `ATTACK_TARGET` memory, otherwise they keep the target without a visibility check.

**Свеча** (step 0.6.7; size M, 1 sign).
- `AFTER_DEATH`: the source check `getEntity() instanceof Player` cuts off PvP. `DeathMark` in the in-memory store of traces: 6 per wearer, 256 per server.
- The thread: `ServerLevel.sendParticles(ServerPlayer, ...)` with the far-display flag (the overload exists, verified; far display to a single player itself is still to be verified).
- Затеплить: an accessor for the private field `ItemEntity.age` (verified: the field is private, `setExtendedLifetime()` sets -6000). `age -= 6000` if `age >= 0`: the total is always 12000 ticks from death. For Малая свеча `age -= 2400`.
- For 0.9: the thread stays until the Заложный is laid to rest.

**Tests.**
- Обход: the marks go to the wearer, not to a neighbor; reserve 10, 8 after Обход; запал 1 - refusal without a lock and without spending; not marked: a boss, the Warden, a villager, a wolf, a golem, a player; a zombie 10 blocks below is marked, at 20 it is not; a second press during the lock - refusal without spending; after 6 s there are no marks, a killed mob loses its mark at once; the list of effects is unchanged.
- Право караула: a bed, a zombie 5 blocks away, the wearer awake within 24 blocks - sleep is allowed; at 30 blocks, or when the wearer is asleep, or in the Nether or the End - forbidden.
- Бессонная: 3 in-game days without sleep with the helmet - the counter is below 72000; without the helmet it grows.
- Калитка: a test on a piglin (the target does not come back). The Свеча tests are not yet written out.

### Settings

Shared switches: [../MANA_CORE.md](../../MANA_CORE.md), «Общие настройки в JSON». Keys of Ночница:
- Обход, if too strong: raise the cost (2) or the lock (20 s).
- `kalitka.*`: the numbers of Отсвет (30 s, +100%).
- `candle.max_total_ticks`: the total lifetime of items from death (12000 ticks). `candle.extend_items`: turn it off and Свеча keeps only the thread.
- `forge: true` on Калитка: the Кресало can strike it out.
- The tuning numbers 36 and 240 are approximate. The presence of the carved pumpkin and the echo shard in 26.3 is not verified against the jar.
- On the server `playersSleepingPercentage` is at most 50.
