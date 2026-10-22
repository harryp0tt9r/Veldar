# Development notes: Dry Wind (Суховей), sword

Implementation notes for Claude and developers, split from [powers/dry_wind.md](../../powers/dry_wind.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to implement

General: there are no custom signs, art, blocks or models. There are no vanilla effects: сухота is custom, without an icon (autotest: the list of the player's vanilla effects does not change). Sizes: M, S, M.

- **Сухота (M, step 0.2.11 together with Подруб, 1.25 steps; the first-сухота drop is +0.05).** `AttackEntityCallback` + `AFTER_DAMAGE` (a record of the direct hit). Speed: a temporary `MOVEMENT_SPEED` modifier, and for flying mobs `FLYING_SPEED` as well (both attributes exist, verified). A mob's damage goes not through `ATTACK_DAMAGE` (the creeper, skeleton, ghast and blaze do not have it) but through the mixin M3 (`hurtServer`): if `source.getEntity()` carries сухота, the damage is multiplied by `1 - 0.08 * N`. The same place gives +10% against a dried-out mob. `SCALE` is synchronized (verified). The mob's `AFTER_DEATH` handles the spread, `VeldarScheduler.every(10)` handles the ash and the reset. All five levels of сухота go through M3, bosses have a cap of 3. Risk: `hurtServer` is a hot path next to the Fabric injections and breaks when a 26.x version changes.
- **Сухота drop.** Paid on the first сухота per mob: a per-wearer set of mob UUIDs, cleared with the 8 s timer; further hits on a mob in the set are free. The drop is 4% of the full reserve through the core ([dev/MANA_CORE.md](../MANA_CORE.md)). Вполсилы (below the line) caps the stacks at 3 and disables drying and ash spread, and pays nothing. Сухоты laid by Перекличка pay no drop. The drop is silent (no noise event for Ищейка); Амулет накопления does not pay it.
- **Сухота test.** Whom the damage source points to in a creeper explosion and a ghast fireball. If not to the mob, the weakness does not apply to them (this is how it is written in the power). Drop tests: one drop per new mob and none for the second hit; after the 8 s timer the mob counts as new; below the line at most 3 stacks, no drying, no spread, no drop; Перекличка stacks pay nothing; no drop in creative or spectator.
- **Жажда (S, step 0.3.10 together with Заслон, 0.85 step).** `mana 3`, `mana_class work`; without Эфир it refuses, takes no food and starts no cooldown. X with a sword, damage of own type bypassing armor, `LivingEntity.heal`, `FoodData.getFoodLevel` / `setFoodLevel`, the thread `TrailParticleOption(Vec3, int, int)` (verified). Healing is suppressed by the combat timers.
- **Перепись (M, step 0.6.8 together with Сторожкий and Засыпь).** `AFTER_KILLED` per sword instance (the count), H through the hand dispatcher (hand first, then armor), сухота from Сухота (shared API), `CanAffect` for targets, the mixin M3 for the species bonus.
- **Gifts.** The presence of crying obsidian and the skull in 26.3 is to be checked against the jar before coding (not verified). The stage 3 gift is the wither skeleton skull («череп скелета-иссушителя», user decision); it drops from the wither skeleton, so only its presence in 26.3 is to be checked.

### Settings

Суховей has no keys of its own. All numbers above live in the JSON of the power registry and are edited without code: the Сухота drop is `drip {share 0.04}` of the full reserve, Жажда `mana 3` (`mana_class work`), Перекличка 20 (`mana_class work`). Shared switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON".
