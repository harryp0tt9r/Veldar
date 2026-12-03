# Development notes: Storm Petrel (Буревестник), leggings

Implementation notes for Claude and developers, split from [powers/storm_petrel.md](../../powers/storm_petrel.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

ROADMAP steps: Торная дорога 0.2.9 (0.85 steps, the per-second drop is +0.05), Вешки 0.3.11 (together with Скок, 0.85 steps), Перекладные 0.6.9 (together with Сполох); refinement 1 is unlocked by a rite in 0.4.8, refinement 2 in 0.6.10.

Common: no power applies a vanilla effect; everything is done with attributes (transient modifiers `veldar:...`). After each power an autotest checks that the effect list of the player and of the target is unchanged. The powers require no items.

**Торная дорога** (size M, 1 sign «Дорога»).
- A pass over players once every 5 ticks, a transient `MOVEMENT_SPEED` modifier (`add_multiplied_total`). The item memory counter «минуты в пути» counts only on-foot movement.
- Storage: `RouteData extends SavedData` keyed by the leggings UUID, with decay and a cap of 8000 cells; writes are batched once a minute.
- Path block (beyond 1.0, a block without a new texture): `veldar:tropa` based on the vanilla `PathBlock` (the constructor is protected, verified). One property `age` 0-7, `randomTick` advances it with probability 1/7, `stepOn` resets it to 0. Breaking it drops dirt. Block tests: drop, chunk edges, explosion, piston; nothing is lost after a server crash.
- Per-second drop through the core ([dev/MANA_CORE.md](../MANA_CORE.md)): `drip.per_second_share 0.007` of the full reserve at the full +30%, scaled by `(bonus - 0.10) / 0.20`; zero at or below +10%. Settled once per second, coalesced with the other packets. Вполсилы (below the line) caps the speed modifier at +10%, free; the full bonus returns when the flask is above 40% (line + 10%). The drop is to pause during the 20 s of Вешки and while Перекладные gives the bonus away (the same suppression as for the modifier): only the seam `BeatenPath.giveAway(player, untilTick)` exists, wired to nothing until 0.3.11 and 0.6.9. «Пока бежишь» is the param `run_blocks` (path walked per paid second); who pays and who is carried: the Russian card.
- Tests: on-foot movement counts; a boat, a minecart, an elytra and a mount do not; decay; cap; the count is halved when the owner changes. Drop: none at +10%; a drop at +30%; the cap below the line; the return at 40%.

**Вешки** (size M, 1 sign «На вешках»).
- A buffer of the last 250 cells of the on-foot path in `RuntimeState` (not saved). A road is a set of cells in trail memory.
- Once every 5 ticks a check "the player stands on a road cell" and a transient `MOVEMENT_SPEED` modifier with a separate property for the rule "the strongest plus half of the weaker, cap +40%".
- Horn: one variant from `GOAT_HORN_SOUND_VARIANTS` with volume 3 (verified).
- Short marks (вешки) live only in server memory, particles every 10 ticks; limit of 64 marks per player and 256 per server, density drops when more than 6 players are nearby. Load-test the particle stream of the вешки.
- Tests: refusal when memory holds fewer than 24 cells, with nothing spent; +25% to another player, +40% to the owner on a trodden road; combat clock; potion and beacon.

**Перекладные** (size S-M, 2 signs).
- H through the dispatcher "hand first, then armor". Test: H on armor with a crystal weapon in hand.
- A transient `MOVEMENT_SPEED` modifier `veldar:relay` on the recipient (`add_multiplied_total`), value taken from `RouteData` at the moment of the press. Removal after 60 s, on the recipient's logout and in the combat clock.
- On the wearer the Торная дорога modifier is suppressed for 20 s with the same property as for Вешки.
- Tests: refusal when the count is below 2, with nothing spent; a repeat on the same player within their 60 s is forbidden.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Storm Petrel keys:
- `veshki.*`: the numbers of Вешки (cells, duration, bonus, cooldown, cost). The other numbers on the card (step +5%, cap +30%, 600 paths, 8000 cells, 20 s without bonus, 60 s transfer) go into the power's data; the exact keys are not defined yet.
- `forge: true` on Вешки and Перекладные enables the Амулет возобновления; copies and powers with an Огрех are not struck.
- `drip {per_second_share 0.007, scale (bonus - 0.10) / 0.20}` on Торная дорога; the free part is the bonus up to +10%.
- `adds`: refinement 1 (`refine_1`) gives Вешки 400 cells, refinement 2 (`refine_2`) gives Перекладные 90 s.
