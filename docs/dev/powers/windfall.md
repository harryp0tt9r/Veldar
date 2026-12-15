# Development notes: Windfall (Бурелом), axe

Implementation notes for Claude and developers, split from [powers/windfall.md](../../powers/windfall.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**Берсерк** (stage 1, key X; plan step 0.2.11 with Сухота, +0.5 rework; written 26.10 on top of the merged streams, commit 0.2.13; size S, 1 sign «Ярость»)
- Code: `windfall/Berserk.java`, numbers in `power/berserk.json` (`ticks`, `attack_speed`, `damage_bonus`, `damage_taken`; values in the Russian card) read by `BerserkRules` at every use; grant in `master_powers/windfall.json` (X, min stage 1, class work).
- State: server memory `UUID -> end tick` (server tick counter, clock seam for tests). Ends at its time, on `AFTER_DEATH`, `LEAVE`, server stop/start; a level change keeps it.
- Speed: transient `ADD_MULTIPLIED_TOTAL` modifier `veldar:berserk_speed` on `ATTACK_SPEED`, re-checked every tick: on while `LoadoutService.sounding(player, berserk)` (the axe sounds in the main hand), off otherwise.
- Damage: two `DamageHooks` at `AFTER_ARMOR`/`ORDER_BONUS`, registered after `drought_dried`: `berserk_blow` (the card's blow bonus when the victim is `CanAffect.enemy`, the source is in `#is_player_attack`, the raging player is both cause and direct entity, and the axe sounds) and `berserk_price` (the card's price on the raging player for `HitSources.mobSourced`, axe or not; not in creative or spectator). Order in the chain: `heavy_hit, drought_dried, berserk_blow, berserk_price, chase_bonus, mace_cap, tocsin_edge`.
- Tell: 24-point resin dust ring at the feet and `entity.ravager.roar` (`Ambience.BERSERK_ROAR`) at the press; `ANGRY_VILLAGER` over the head and 3 resin dust every 10 ticks. Sign `veldar:berserk` (sprite from `tools/gen_hud_sprites.py`, an axe), its ring is the rage.
- Tests: `BerserkGameTest` (13 server tests: press, lock, no Ether, no axe, ring and roar, the 10 s, speed follows the axe, death and leaving, the blow on enemies and not on others, a real blow, the price from mobs and not from players/fall/lava/creative, a real mob hit, lang); client screenshot `berserk_rage` after a real X press.
- Memory: the counter `trees_felled` is defined in `MemoryRules`; no game event bumps any master counter yet.

The axe has no tree-felling mechanic: breaking a log with it follows the vanilla single-block path.

**Дымокур** (stage 2, key H)
- `windfall/Smoke.java` filters living candidates using `CanAffect.offensive`, range, horizontal angle and a collider ray from the player's eyes. It checks them nearest first and counts successful interruptions toward the target cap.
- Only a running `MeleeAttackGoal` with its target in vanilla melee range and line of sight can have its next-attack counter moved. A running `RangedBowAttackGoal` must be drawing a bow. It stops using the item without release and waits before drawing again. The two goal accessors target the attack counters in Minecraft 26.3. Target, goal, navigation and Berserk continue normally.
- The accepted press swings the axe, plays the sweep sound and sends a brown fan of particles clipped against solid blocks. No active interruption is saved or synchronized apart from vanilla goal, item and attack state.
- Server tests cover both running goals, bounds, refusal, cost and the Berserk follow-up. The client test drives H and captures `smoke_sweep`.

**Был человек** (step 0.6.5 «Милость и Вернуть», size M, 1 sign «Души»)
- `AFTER_KILLED` with a check of the axe instance and the tag `#veldar:risen`; `RuntimeState` (souls per player); a pass once every 10 ticks over `PlayerLookup.around`; `LivingEntity.heal`; `sendParticles`; the apple counter (real-time days); the mob's `tickCount < 100` at death (the filter "younger than 5 s"). Risen with the mark «обряд» (raised at the Горнило) give no souls and no drops.
- «Вернуть» is the second consumer of the shared death-rescue node (`ALLOW_DEATH`; order: Порука, then «Вернуть»; one rescue per death). The node is built in step 0.2.6 together with Набат.
- Велдар is an ordinary zombie by type, but a boss by tag: `CanAffect` and the risen condition look at the tag, not at the type. Test: no apple drops from Велдар.
- Sensitivity test: Милость does not lower Эфир below 10%, «Вернуть» does.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Бурелом keys:

| Key or flag | What it configures |
|---|---|
| `grant.cooldown` | lock of Дымокур (the same key as for Подколодная) |
| `#veldar:risen`, `#veldar:bosses` | tags of the risen and of bosses |

The smoke parameters in `power/smoke.json` are `radius`, `cone_degrees`, `max_targets`, `interrupt_ticks` and `melee_ready_ticks`. Old definitions that omit those parameters use the shipped defaults.
