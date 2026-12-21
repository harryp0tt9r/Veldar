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

**Свеча** (0.6.7).
- `Candle` tracks ally obelisks in memory from the grave module's `CREATED` event, with a cap of 256 recent records. The wearer's own last obelisk comes from `GravesApi.getLastGraveOf`. Both paths require a loaded, placed, nonempty engine obelisk with power above zero. PvP graves and memorials are excluded. Threads end at age 36,000 ticks, on removal, on emptying, on purification, or on lighting. The wearer gets private particles and an icon counting up to six threads.
- H chooses the nearest eligible thread, preferring the wearer's own thread at equal distance. With no thread in reach, it chooses the closest eligible obelisk within 8 blocks. Both the display and H use the squared 3D distance from the player's feet to the center of the lower block. The default inclusive reach is 160 blocks. The opened stage-III node `veldar:candle_thread_reach` supplies 240 through the resolved power definition. The base grant still charges 8 plus one per full 20 blocks, capped at 16 before cost modifiers, with a 900-tick cooldown.
- The quiet circle lasts 3,600 ticks within an 8-block radius. A wearer can light three circles, with one circle per obelisk. Hostile mobs inside lose targets more than 2 blocks away and cannot reacquire them beyond that distance. Bosses and the Warden are excluded. `ObeliskDrain` exempts players inside the circle from the lit obelisk's drain. Other obelisks can still drain them. The wearer and the fallen player get the existing Candle icon.

**Tests.**
- Обход: the marks go to the wearer and to an ally within 16 blocks, not to a stranger, not to an ally beyond 16 blocks or in combat hours; reserve 10, 8 after Обход; эфир 1 - refusal without a lock and without spending; not marked: a boss, a villager, a wolf, a golem, a player; the Warden gets only the dark mark and no power affects it; a zombie 10 blocks below is marked, at 20 it is not; a second press during the lock - refusal without spending; after 6 s there are no marks, a killed mob loses its mark at once; the list of effects is unchanged.
- Право караула: a bed, a zombie 5 blocks away, the wearer awake within 24 blocks - sleep is allowed; at 30 blocks, or when the wearer is asleep, or in the Nether or the End - forbidden.
- Калитка: a test on a piglin (the target does not come back); self lasts 8 s; Отсвет 20 s at x1.5.
- Свеча: `StageEightRescueGameTest` exercises H, the base and tuned reach for own and ally threads, the cost cap, loss of mob targeting, and drain resuming on expiry. `ThirdRescueClientGameTest` lights a PvE obelisk via H, observes the thread icon giving way to the circle icon, and checks expiry and the nearby fallback after the remote thread has gone.

### Settings

Shared switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Keys of Ночница:
- Обход, if too strong: raise the cost (2) or the lock (20 s).
- `kalitka.self_ticks 160`; `otsvet.ticks 400`, `otsvet.mult 1.5` (Отсвет: 20 s, +50%).
- `per_20_blocks` in `power/candle.json` sets the price increment. The stage-III tuning supplies `candle_thread_reach`.
- `forge: true` on Калитка: the Амулет возобновления can repeat it before the cooldown ends.
- On the server `playersSleepingPercentage` is at most 50.
