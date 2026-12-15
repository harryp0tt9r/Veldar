# Development notes: Night Hag (Ночница), helmet

Implementation notes for Claude and developers, split from [powers/night_hag.md](../../powers/night_hag.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to implement

**Обход** (step 0.2.12 together with Гон, 1.25 steps; size S-M, 1 sign; the shared marks and the Warden mark are +0.2 of it). Built in 0.2.12 (`patrol/Patrol`, `patrol/NightWatch`, params in `power/patrol.json`); the 0.2 cut rule no longer applies.
- Pressing `PowerKey.X` with an empty hand. There is no vanilla Glowing: the marks are custom, visible to the wearer and to allies within 16 blocks. `Patrol` keeps one session per presser in server memory for 120 ticks; its viewers are the presser and every other player within 16 blocks who is not in combat hours at the press. Every 5 ticks (and at the press) the session looks for the 12 nearest enemies (`CanAffect.enemy`, never a boss) in its reach.
- Warden: a mark of its own dark kind on top of the 12, only seen; the Warden stays excluded from every effect by `CanAffect` (no power touches it).
- The mark: not server particles (the client depth-tests them, so they cannot show «даже за стеной»). The server sends `PatrolMarksPayload` (entity ids, kinds, time left) to each viewer, and the client outlines those entities for itself alone: `ClientPatrol` plus the client mixins `PatrolMinecraftMixin` (`Minecraft.shouldEntityAppearGlowing`) and `PatrolEntityMixin` (`Entity.getTeamColor`: moon `0xB9C6F2`, dark for the Warden). The Glowing effect and the shared flag are not touched. A session that ends sends an empty payload.
- Cost and lock: `ManaService.cost(ctx)` and `CooldownService`; the lock is not drawn in the row. There is no block.

**Право караула** (step 0.2.12; size S).
- Право караула works only in the Overworld: in the Nether and the End the bed explodes, so there is nowhere to sleep.
- `EntitySleepEvents.ALLOW_NEARBY_MONSTERS` (verified): if an awake player in a helmet is within 24 blocks of the sleeper, sleep is allowed. The guard is looked up at that event (`NightWatch`), there is no sweep over the sleeping players; the line «Ночница в карауле: спите» is sent at the end of the same tick, after vanilla's sleep-status line.
- The mixin `SleepStatus.update` (a wrapper around the `isSpectator` call, verified in the bytecode) is deferred until playtesting. Without it the night is skipped if `playersSleepingPercentage` on the server is at most 50 (record this in the server README and in `CHECKLIST`).
- The helmet gives no light: natural spawning is impossible closer than 24 blocks to any player (`NaturalSpawner.isRightDistanceToPlayerAndSpawnPoint`, the constant 576 = 24 squared, verified in the bytecode).

**Калитка** (step 0.3.7, 0.85 step; size M, 2 signs; phantoms are off on the server). Built in 0.3.7 (`patrol/Wicket`, `patrol/WicketRules`, params in `power/wicket.json`).
- Active Wicket caps visibility inside `TargetingConditions.test` using `visibility_range` divided by the positive range the AI supplies. Standard targeting goals supply the effective `follow_range`, including attribute modifiers. Vanilla applies a 2-block minimum at positive ranges and skips the distance check at range zero. Line of sight still applies. Отсвет multiplies the original `LivingEntity.getVisibilityPercent` by `otsvet.mult` (1.5) while Wicket is inactive. GameTests cover the default 2 blocks and 6 blocks after `/reload`.
- At the start `Mob.setTarget(null)`, and for piglins and hoglins also erasing the `ATTACK_TARGET` memory, otherwise they keep the target without a visibility check. Bosses and the Warden stay excluded through `CanAffect.enemy`.
- Durations: `kalitka.self_ticks 160` (8 s on yourself, the same as on a friend), `otsvet.ticks 400` (20 s). The two transient maps expire independently; hitting a mob or taking mob damage ends only Wicket. Death, logout, level change and server stop clear both. Signs use the existing SignService and the two new 16x16 sprites; there is no MobEffect or new network/persistent model.
- Integration result: 1040 server tests and the full client suite are green. Fresh review found no blocker/major/minor. PNG presence and structure were checked automatically; visual readability was not reviewed because of HTTP 400.

**Свеча** (step 0.6.7; size M 0.6, 1 sign).
- Obelisk layer ([dev/MASTER_POWERS.md](../MASTER_POWERS.md), «Death graves»): the module's `CREATED` event gives the position, the owner and the killer-is-player flag, which cuts off PvP (no thread). Threads live in the in-memory store: 6 per wearer, 256 per server.
- Thread lifetime: it starts on `CREATED` and ends on `FRESH_ENDED` (outcome OPEN or ROOTED) or on `REMOVED` (emptied by anyone, broken, admin); no polling. The obelisk never moves, so the thread position never changes. Max lifetime `candle.thread_max_ticks 36000`, the same 30 minutes as the time to the root check (the Russian doc: «Нить стоит 30 минут или пока обелиск не опустеет»).
- The thread: `ServerLevel.sendParticles(ServerPlayer, ...)` with the far-display flag (the overload exists, verified; far display to a single player itself is still to be verified).
- Затеплить target: the nearest live thread anywhere in the world; with no live thread, the nearest FRESH, OPEN or ROOTED obelisk of a non-PvP death within `candle.near_reach 8` blocks (module query «obelisks near a position»). Price as for a thread (8 at that range).
- Затеплить: the quiet circle goes through the Калитка `getVisibilityPercent` mixin with a circle registry (centre, radius `candle.circle_radius 8`, expiry `candle.circle_ticks 3600`, at most 3 per wearer, one per obelisk). A mob inside a circle loses its target (as in Калитка at the start) and sees players only from 2 blocks; bosses and the Warden are excluded by `CanAffect`. The drain tick of the module reads the same circle registry as before: a player inside any live circle is not drained by an obelisk of any draining state (FRESH, OPEN, ROOTED); the circle does not depend on the thread, so a candle lit at a FRESH obelisk keeps its 3 minutes after `FRESH_ENDED` (the circle is on top of what it already does to mobs). The fallen player reads «Свеча горит: у обелиска тихо 3 минуты». Cost 8 + 1 per 20 blocks between wearer and obelisk, any distance in the world.
- Малая свеча (JSON): thread 64 blocks for up to 12000 ticks, circle radius 4 for 1200 ticks, one candle at a time.
- For 0.9: the thread stays until the Заложный is laid to rest.

**Tests.**
- Обход: the marks go to the wearer and to an ally within 16 blocks, not to a stranger, not to an ally beyond 16 blocks or in combat hours; reserve 10, 8 after Обход; эфир 1 - refusal without a lock and without spending; not marked: a boss, a villager, a wolf, a golem, a player; the Warden gets only the dark mark and no power affects it; a zombie 10 blocks below is marked, at 20 it is not; a second press during the lock - refusal without spending; after 6 s there are no marks, a killed mob loses its mark at once; the list of effects is unchanged.
- Право караула: a bed, a zombie 5 blocks away, the wearer awake within 24 blocks - sleep is allowed; at 30 blocks, or when the wearer is asleep, or in the Nether or the End - forbidden.
- Калитка: a test on a piglin (the target does not come back); self lasts 8 s; Отсвет 20 s at x1.5.
- Свеча: the thread starts on `CREATED` and ends on `FRESH_ENDED` (30 minutes, both outcomes) and on `REMOVED` (emptied by anyone, broken, admin); no thread after a player kill; the circle drops the targets of mobs inside it, the Warden is untouched; a player inside the circle is not drained by the obelisk (FRESH, OPEN and ROOTED), one outside is; a candle lit just before minute 30 still holds its circle after `FRESH_ENDED`.

### Settings

Shared switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Keys of Ночница:
- Обход, if too strong: raise the cost (2) or the lock (20 s).
- `kalitka.self_ticks 160`; `otsvet.ticks 400`, `otsvet.mult 1.5` (Отсвет: 20 s, +50%).
- `candle.circle_radius 8`, `candle.circle_ticks 3600`, `candle.thread_max_ticks 36000`, `candle.near_reach 8`.
- `forge: true` on Калитка: the Амулет возобновления can repeat it before the cooldown ends.
- The tuning numbers 36 and 240 are approximate. The presence of the carved pumpkin and the echo shard in 26.3 is not verified against the jar.
- On the server `playersSleepingPercentage` is at most 50.
