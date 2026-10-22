# Development notes: Snake Tongue (Змееуст), bow

Implementation notes for Claude and developers, split from [powers/snake_tongue.md](../../powers/snake_tongue.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**Гон** (step 0.2.12 together with Обход, 1.0 step; size M, 1 sign «След»).
- The tag on the arrow is placed in `MasterBowItem.createProjectile`, the course correction is done elsewhere. Verified from the bytecode: `ProjectileWeaponItem.shoot` creates the arrow in `createProjectile`, then `Projectile.spawnProjectile` calls a lambda with the abstract `shootProjectile`, and `BowItem.shootProjectile` does `projectile.shootFromRotation(...)` and overwrites any direction correction.
- Therefore `MasterBowItem` overrides `protected shootProjectile(LivingEntity, Projectile, int, float, float, float, LivingEntity)`: it looks for a target with a След, computes the vector, calls `projectile.shoot(dx, dy, dz, power, uncertainty)`.
- Гон is on the 0.2 cut list: if steps 0.2.1-0.2.7 cost more than 9 steps (about 23 million tokens), Гон, Обход and the accounting move to 0.3 (minus 1.25 steps).
- След is applied via `AFTER_DAMAGE`, the 20% and 10% bonus goes into the shared damage mixin M3, the particle trail via `sendParticles`.
- Storage: short marks live only in server memory and are drawn with particles once every 10 ticks; limit of 64 marks per player and 256 per server, particle density drops when more than 6 players are nearby.

**Подколодная** (step 0.3.9, 1.0; size M, on the edge of L; 1 sign).
- Charge in `RuntimeState`; tag on the arrow `veldar:arrow_tag` via `createProjectile`; polling of arrows that have stopped.
- Step-by-step simulation of the snake on the path service `PathCrawler` shared with Вьюн: block passability, a step up and down by 1, chunk-loaded check, loaded chunks only. The target is taken from the shared node `CanAffect`.
- Custom poison: a timer in a map; `hurtServer` damage on behalf of the player.
- Fallback (minus 0.7 steps): the snake without pathfinding, a homing projectile with a 14-block range, `PathCrawler` stays only for Вьюн. Cut first if 0.3 grows or 0.3.8 gives trouble.

**Искупление** (step 0.6.2, risky; size M, 1 sign «Отвод»).
- «Сквозь своих»: mixin on `AbstractArrow.canHitEntity` (the method is protected, verified).
- Отвод: a pass once every 2 ticks over `Projectile` within 24 blocks (owner `Enemy`, distance to the protected one, dot product of the velocity).
- The H key goes through the dispatcher ("hand first, then armor"); for Змееуст it toggles Отвод.

**Tests.** The snake does not pass through walls or into unloaded chunks. Damage deflected by Отвод does not give the Тлеющий a глоток. Отвод does not touch projectiles of players, bosses and explosions. The cost of the pass over projectiles with 10 players is a load: check by measurement. In total the master has 3 signs: «След», «Подколодная», «Отвод».

### Settings

Common switches: [../MANA_CORE.md](../../MANA_CORE.md), «Общие настройки в JSON»; `cost_scale_stage3` for Змееуст applies to Отвод. Змееуст keys:

| Key or flag | What it configures |
|---|---|
| the Гон course-correction flag (name not set yet) | on by default |
| `grant.cooldown` | lock of Подколодная, currently 10 s |

The grant and the numbers of the powers are changed by a line in the JSON (the key names will be set by the implementation).
