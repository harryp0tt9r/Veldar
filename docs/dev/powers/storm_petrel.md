# Development notes: Storm Petrel (Буревестник), leggings

Implementation notes for Claude and developers, split from [powers/storm_petrel.md](../../powers/storm_petrel.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

ROADMAP steps: Торная дорога 0.2.9 (0.85 steps, the per-second drop is +0.05), Вешки 0.3.11 (together with Скок, 0.85 steps), Перекладные 0.6.9 (together with Сполох); refinement 1 is unlocked by a rite in 0.4.8, refinement 2 in 0.6.10.

Common: no power applies a vanilla effect; everything is done with attributes (transient modifiers `veldar:...`). After each power an autotest checks that the effect list of the player and of the target is unchanged. The powers require no items.

**Торная дорога** (size M, 1 sign «Дорога»).
- A pass over players once every 5 ticks, a transient `MOVEMENT_SPEED` modifier (`add_multiplied_total`). The item memory counter «минуты в пути» counts only on-foot movement.
- Storage: `RouteData extends SavedData` keyed by the leggings UUID, with decay and a cap of 8000 cells; writes are batched once a minute.
- Path block (beyond 1.0, a block without a new texture): `veldar:tropa` based on the vanilla `PathBlock` (the constructor is protected, verified). One property `age` 0-7, `randomTick` advances it with probability 1/7, `stepOn` resets it to 0. Breaking it drops dirt. Block tests: drop, chunk edges, explosion, piston; nothing is lost after a server crash.
- Per-second drop through the core ([dev/MANA_CORE.md](../MANA_CORE.md)): `drip.per_second_share 0.007` of the full reserve at the full +30%, scaled by `(bonus - 0.10) / 0.20`; zero at or below +10%. Settled once per second, coalesced with the other packets. Вполсилы (below the line) caps the speed modifier at +10%, free; the full bonus returns when the flask is above 40% (line + 10%). The drop is to pause during the 20 s of Вешки and while Перекладные gives the bonus away (the same suppression as for the modifier): `BeatenPath.giveAway(player, untilTick)` is wired to Вешки in 0.3.11. «Пока бежишь» is the param `run_blocks` (path walked per paid second); who pays and who is carried: the Russian card.
- Tests: on-foot movement counts; a boat, a minecart, an elytra and a mount do not; decay; cap; the count is halved when the owner changes. Drop: none at +10%; a drop at +30%; the cap below the line; the return at 40%.

**Вешки** (size M, 1 sign «На вешках»).
- `BeatenPath` samples foot travel every tick for recent history and keeps its existing five-tick interval for the saved counts. `Waymarks` keeps up to 250 distinct cells in memory per wearer and leggings instance. Each cell belongs to a dimension. The active road is a separate snapshot per caster, with an index by dimension and supporting block.
- Every 5 ticks `BeatenPath` combines the shared and personal road bonuses in its existing transient `MOVEMENT_SPEED` modifier. The stronger bonus gets half the weaker, up to +40%. The combined result competes with the vanilla Speed effect from a potion or beacon. Overlapping roads give one shared bonus. At equal strength the sign shows the latest expiry.
- The owner gives up the personal bonus and drip for 400 ticks, including across relog. Walking off a live road fades the shared bonus over 20 ticks. The sign goes away on departure. The shared bonus is dropped at expiry, on death, on teleport and in combat.
- One goat horn at the first road cell, volume 3. `Waymarks.HORN_NOISE` exposes the separate 48-block hearing signal at the wearer on a successful press. Калитка and sleep suppress that signal. Ищейка and the noise bus are scheduled for 0.5.6.
- Shared trail memory holds the visual marks only. The renderer emits posts and ground dust every 10 ticks within 48 blocks, with the shared 64-per-owner and 256-per-server limits. Density drops with more than six nearby players. Cell lookup and drawing avoid loading chunks. Decorative marks yield to functional marks such as Падучие.

**Перекладные** (size S-M, 2 signs).
- H through the dispatcher "hand first, then armor". Test: H on armor with a crystal weapon in hand.
- A transient `MOVEMENT_SPEED` modifier `veldar:relay` on the recipient (`add_multiplied_total`), value taken from `RouteData` at the moment of the press. Removal after 60 s, on the recipient's logout and in the combat clock.
- On the wearer the Торная дорога modifier is suppressed for 20 s with the same property as for Вешки.
- Tests: refusal when the count is below 2, with nothing spent; a repeat on the same player within their 60 s is forbidden.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Storm Petrel keys:
- `power/waymarks.json` holds the cell limits, duration, speed, suppression, fade, marker spacing, radius and horn volume in `params`. `master_powers/storm_petrel.json` holds the stage-II Z grant, 18 Ether and 3600 ticks of cooldown.
- The planned `forge` flag and Амулет возобновления follow the forge implementation.
- `drip {per_second_share 0.007, scale (bonus - 0.10) / 0.20}` on Торная дорога; the free part is the bonus up to +10%.
- `adds`: refinement 1 (`refine_1`) gives Вешки 400 cells, refinement 2 (`refine_2`) gives Перекладные 90 s.
