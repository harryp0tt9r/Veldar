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

**Вешки** (size M, signs «Разгон Вешек» and «На вешках»).
- A successful Z starts a 100-tick run tied to the wearer, leggings instance and dimension. The dispatcher owns the 18 Ether charge and 3600-tick cooldown. Activation requires a living, grounded player on dry land outside combat. Speed becomes available on the press and movement remains under player control.
- The active run samples actual, loaded supporting blocks after accepted moves and on each server tick. Outside active runs, the personal five-tick pass still handles Торная дорога. A first grounded horizontal step between adjoining supports publishes the reached cell and replaces the owner's prior road. With uninterrupted footing from activation, it also publishes the starting cell. Each later accepted step can index another cell. A stationary or refused press leaves the prior road in place. The road lasts 24000 ticks after publication, has at most 250 distinct supports, and lives in server memory. `RouteData` still stores only the persistent Торная дорога counts.
- During a run, the grounded bonus is +40% and a transient `STEP_HEIGHT` modifier raises the effective step to 1 block. Water, lava, flight and loss of ground pause those modifiers and break the sampling sequence. A fresh dry support anchors the next step. Mounting, teleport, level change, logout, death, equipment loss and combat clear the run. The ordinary collision and fall paths handle stairs, walls, low ceilings and drops.
- Shared road lookup uses the dimension and supporting block. `BeatenPath` applies one transient `MOVEMENT_SPEED` modifier. The best shared road or run contributes once, then the stronger of that contribution and Торная дорога gets half the weaker, up to +40%. This bonus competes with vanilla Speed. The owner gives up the personal Торная дорога bonus and drip for 400 ticks. Walking off a live road fades its shared +25% bonus over 20 ticks.
- Z plays the goat horn at the wearer (volume 3) and exposes the same 48-block hearing signal via `Waymarks.HORN_NOISE`, with the existing Калитка and sleep guards. The press sign shows the run timer. The shared road sign shows the road's remaining lifetime.
- Shared trail memory holds the visual marks only. The start has its own marker, followed by directional marks spaced about five cells apart. The renderer uses the existing 10-tick pass within 48 blocks, the 64-per-owner and 256-per-server limits, and reduced density in crowds. Both sampling and rendering avoid loading chunks. Decorative marks yield to functional marks such as Падучие.

**Перекладные** (size S-M, 2 signs).
- H through the dispatcher "hand first, then armor". Test: H on armor with a crystal weapon in hand.
- The transfer uses the shared Вешки and Торная дорога movement modifier. The recipient keeps the boost for 60 s, or 120 s with the stage III tuning `relay_ally_duration` (`relay_ally_ticks = 2400`). Its validity depends on the original leggings, road and both players. The solo repeat lasts 5 s.
- On the wearer the Торная дорога modifier is suppressed for 20 s with the same property as for Вешки.
- Tests: refusal when the count is below 2, with nothing spent; a repeat on the same player while a transfer is active is forbidden.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Storm Petrel keys:
- `power/waymarks.json` holds `run_ticks`, `run_bonus`, `step_height`, the cell limit, road duration and bonus, suppression, fade, marker spacing, radius and horn volume in `params`. `master_powers/storm_petrel.json` holds the stage-II Z grant, 18 Ether and 3600 ticks of cooldown. The former `min_cells` parameter is obsolete. Older overrides use the run defaults when the new keys are absent. `cells` is clamped to 2–250 and `marker_spacing` has a minimum of 4.
- The planned `forge` flag and Амулет возобновления follow the forge implementation.
- `drip {per_second_share 0.007, scale (bonus - 0.10) / 0.20}` on Торная дорога; the free part is the bonus up to +10%.
- Planned refinement 1 (`refine_1`) raises the Вешки cell limit to 400. Stage III tuning `relay_ally_duration` extends the ally transfer to 120 s.
