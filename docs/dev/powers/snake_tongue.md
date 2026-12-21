# Development notes: Snake Tongue (Змееуст), bow

Implementation notes for Claude and developers, split from [powers/snake_tongue.md](../../powers/snake_tongue.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**Гон** (step 0.2.12 together with Обход, 1.25 steps for the pair: Гон +0.05 for the steer drop and the 20% ally bonus, the shared Обход +0.2 (see `night_hag.md`); size M, 1 sign «След»).
- The tag on the arrow is placed in `MasterBowItem.createProjectile`, the course correction is done elsewhere. Verified from the bytecode: `ProjectileWeaponItem.shoot` creates the arrow in `createProjectile`, then `Projectile.spawnProjectile` calls a lambda with the abstract `shootProjectile`, and `BowItem.shootProjectile` does `projectile.shootFromRotation(...)` and overwrites any direction correction.
- Therefore `MasterBowItem` overrides `protected shootProjectile(LivingEntity, Projectile, int, float, float, float, LivingEntity)`: it calls ChaseSteer after vanilla sets the motion. ChaseSteer compares the initial ballistic path with eligible marked mobs and checks the corrected path before charging the drop.
- Built in 0.2.12 (`chase/Chase`, `chase/ChaseSteer`, params in `power/chase.json`); the 0.2 cut rule no longer applies.
- След is applied via `AFTER_DAMAGE`, the 20% bonus (own arrows and allies' arrows alike, param `bonus 0.2`) goes into the `DamageHooks` chain of the damage mixin M3 (`AFTER_ARMOR`, `ORDER_BONUS`, hook `chase_bonus`), the particle trail via `sendParticles` to each viewer.
- Drop: the steer pays at the steer moment, inside the `shootProjectile` override, only when the correction really turns the arrow: `ManaService.drip(player, power, "arrow")` (the data trigger is `arrow`, `Chase.TRIGGER`; class П, share 0.02, see [../MANA_CORE.md](../MANA_CORE.md)). If it returns «вполсилы» (below the line), skip the correction and shoot straight; marks and the bonus stay. No drop in creative or spectator, and none for a shot at a player.
- Storage: short marks live only in server memory and are drawn with particles once every 10 ticks; limit of 64 marks per player and 256 per server, particle density drops when more than 6 players are nearby. The След has its own store keyed by the mob (not `TrailMemory`, whose marks are fixed points) with the same limits from `power_rules.json`.

**Подколодная** (step 0.3.9, 1.05 steps, +0.05 for the 3 s hold; size M, on the edge of L; 1 sign).
- The X dispatcher pays for the charge and starts the lock. The charge lives in `RuntimeState`. `MasterBowItem.createProjectile` transfers it to one arrow as a transient `veldar:arrow_tag` attachment. The first block or entity collision consumes the attachment. An entity collision carries its mob to the crawler, which checks eligibility on the server tick after arrow damage.
- Step-by-step simulation of the snake on the path service `PathCrawler` shared with Вьюн. Crawlers navigate passable blocks in loaded chunks and can step up or down by one block. Selection uses `CanAffect` and the bounded path search. A reachable, eligible direct target takes priority. Otherwise the crawler looks for a target near the impact for up to 200 ticks. The chase clock starts on acquisition, with a default of 60 ticks at 0.3 blocks per tick. A crawler can acquire one replacement in the original chase time. Target selection and replanning share the `PathCrawler` admission limit with Вьюн. The five-tick stuck limit counts stationary, admitted work.
- The bite lays a След through `Chase` and starts a poison timer. The `veldar:adder` damage type credits the shooter and bypasses the damage cooldown so an arrow hit or repeated bite cannot suppress the configured damage.
- The bite applies the transient `veldar:snake_hold` modifier on `MOVEMENT_SPEED` using `ADD_MULTIPLIED_TOTAL`. A second bite refreshes the timers and the modifier. The hold and poison end independently.
- `veldar:adder_second_snake` is a stage II tuning. The owner can apply it in the crucible for six deposited Jacinth shards and one held Veladium ingot. The arrow captures the tuning when fired. Two crawlers from one arrow reserve distinct target IDs for that shot and share the charge, price and cooldown.
- `AdderVisualPayload` carries the authoritative traveled arc and retains exact turns. `ClientAdder` buffers two ticks of motion and samples all Plains Snake joints on the same arc. `AdderRenderer` submits that model locally. Waiting, results and refusals appear as bottom-left signs.

**Отвод** (base) and optional tunings (step 0.6.2).
- `MasterBowItem.createProjectile` marks an authorized stage III shot with the `atonement_pass_through` tuning. `AbstractArrow.canHitEntity` ignores villagers, traders and tame animals before vanilla evaluates a collision. The mark persists with the arrow and is independent of H.
- The H dispatcher accepts the main hand by default and either hand with `atonement_offhand`. The first valid impact within 100 ticks spends 3 Ether and sets a field for 60 ticks. One field per owner can be placed in each 10-tick window. Base fields deflect up to four projectiles per tick. An offhand field limits deflection to one projectile per owner per 10 ticks.
- The server checks the projected path through the field and clips it against blocks before diverting hostile mob projectiles. Bow, toggle, dimension and owner are rechecked while the field is active.

**Tests.** No drop without a steer (an arrow the correction did not turn costs nothing); below the line the arrow flies straight and marks and the bonus stay. The hold is removed after 60 ticks. The effect list of the master is unchanged (the hold is an attribute, not a potion effect). The snake does not pass through walls or into unloaded chunks. Damage deflected by Отвод does not give the Пожиратель a глоток. Отвод does not touch projectiles of players, bosses and explosions. The cost of the pass over projectiles with 10 players is a load: check by measurement. In total the master has 3 signs: «След», «Подколодная», «Отвод».

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON"; Змееуст keys:

| Key or flag | What it configures |
|---|---|
| `steer` (param of `power/chase.json`) | the Гон course-correction flag, `1` = on (params hold numbers) |
| `near_miss`, `cone_degrees`, `max_turn_degrees`, `steer_range` | 1-block miss window from the natural trajectory to the target, 12° aim half-angle, 12° maximum launch correction, 32-block acquisition range |
| `bonus` (param) | bonus of any player's arrow on a marked mob, `0.2` |
| `drip` of `power/chase.json` | `{trigger arrow, share 0.02}`: the price of one steer |
| `grant.cooldown` | lock of Подколодная, currently 10 s |
| `grant.mana` for Подколодная | 8 Ether |
| `bite`, `search`, `crawl_speed`, `crawl_ticks`, `stuck_ticks` of `power/adder.json` | 18 damage, 18 blocks, 0.3 blocks per tick, 60 ticks to move and 5 ticks without movement |
| `charge_ticks` of `power/adder.json` | 200 ticks to take the shot |
| `hold_ticks`, `hold_slow` of `power/adder.json` | 60 ticks at half speed |
| `poison_damage`, `poison_period`, `poison_hits` of `power/adder.json` | 1 damage every 20 ticks for 6 hits |
| `grant.mana` for Отвод | 3 Ether per field |
| `pause_ticks` of `power/atonement.json` | 10 ticks between fields |

The grant and power parameters are read from JSON. Existing Chase keys still load. The solver bounds `cone_degrees` to 90°, `steer_range` to 64 blocks and `steer_spread` to the vanilla value of 1.
