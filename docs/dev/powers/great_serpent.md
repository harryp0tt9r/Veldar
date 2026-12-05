# Development notes: Great Serpent (Полоз), pickaxe

Implementation notes for Claude and developers, split from [powers/great_serpent.md](../../powers/great_serpent.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**Сердце жилы (0.2.10, together with the block node, Гул's копание 3x3 and Ров, 2.0 steps for the step: block node and vein 1.2, +0.05 for the vein drop, +0.4 for the 3x3 digging, +0.35 for Ров).** `PlayerBlockBreakEvents.AFTER`; `BlockBreaker` queue with `gameMode.destroyBlock`; ring of placed blocks (mixin M8, already in the plan).
- Drop: one price per pulled block inside the `BlockBreaker` vein job, `ManaService.drip(player, power, "vein_block")` (class П, share 0.025, see [../MANA_CORE.md](../MANA_CORE.md)); a block pulled beyond the one the player broke. A vein of 8 costs 7 x 2.5% = 17.5% of the reserve. Crouching takes one block and pays nothing. When `drip` returns «вполсилы» (below the line), the job pulls at most 3 blocks and skips the heart. No drop in creative or spectator. Quiet: no Ищейка call.
- For the second growth and the cap (beyond 1.0): `VeinData extends SavedData` with the cap, the expiry and the set of "second growth" positions, regrowth once a minute for hearts in loaded chunks. Size M without them, up to L with them. No art. Fallback if Сторожкий fails: Сердце жилы at stage 3 pulls the vein up to 16 blocks.

**Вьюн (implemented in 0.3.8, step [!], 1.2 steps).**
- `PowerKey.X` dispatches to `Bindweed`. `PathCrawler` reads only already loaded full chunks through `ServerChunkCache.getChunkNow`. `vyun/ores.json` maps the offhand item to ore. The power reads the cumulative stage and refinement additions.
- The trail session lives in `RuntimeState`. The server scheduler checks the route and takes `ManaService.drain` every 10 ticks from activation. The search and the road both use the cost multiplier of `ManaHooks`. Refusal after finding a route uses its actual length for the estimate.
- `PathCrawler` accepts a caller-defined target and can be reused by Подколодная. It checks walkable air, one-block steps, the world border and the loaded neighborhood for lava.
- Size M, one sign with a 60-second ring and the distance. The flask shows the forecast for the next 10 seconds. The 0.3.8 Spark measurement uses loaded terrain and the production ore matcher.
- The unload GameTest checks that losing a route chunk clears the trail before further drain. The estimate uses the nominal speed of 4.3 blocks per second.

**Сторожкий (0.6.8, together with Перепись).** `PlayerBlockBreakEvents.BEFORE/AFTER` (scan of neighbors, ring of the broken blocks with their original state); `ServerLevel.setBlock` with item consumption per the block's loot table; `getEntities` check per cell; H via the hand dispatcher. The remainder rule in `PowerDispatcher`. Size M, two sounds, no icon.

**Strings and distances of Вьюн.**

- Start: «Вьюн: железо, 22 блока. X - отпустить». Unknown ore: «Вьюн этой руды не знает: её открывает улучшение на Горниле» (a hint where to grow). Not enough эфир: «Вьюну не хватит эфира дойти (нужно 11)».
- Outcomes: arrived within 3.5 blocks of the ore - «Вьюн привёл к жиле: железо»; X again - «Вьюн отпущен»; ran out of эфир - «Вьюн погас: нет эфира»; 15 s without progress (the ore did not get 2 blocks closer) - «Вьюн потух: ты стоишь»; 60 s limit - «Вьюн потух»; farther than 64 blocks from the place of the search - «Вьюн потерял тебя»; pickaxe not in hand for longer than 5 s - «Вьюн потух: нет кирки»; the ore was broken by someone else - «Жилу уже взяли»; death, world change, logout - silent. In every case the search is not refunded, the road stops flowing, 8 s lock.
- Remainder-rule message of Засыпь (Полоз has no event powers of his own, so it shows only with crystal copies of event powers in another item): «Засыпь: оставь эфир на Заслон (нужно 14).»
- Cap of Сердце жилы (if enabled): «жила не поддаётся: до утра».
- First drop into «вполсилы» per real hour (one action-bar line per power): «Сердце жилы: ниже черты, вполсилы».

**Calculation and safeguards.**

- Travel time = 1.2 x blocks / 4.3 s. Examples: iron 20 blocks at stage 2 - 6 + 2.8 = 8.8 (23% of entry); iron 32 - 6 + 4.5 = 10.5 (28%); gold 32 after refinement 1 - 12.5 (33%); iron 30 at stage 3 - 9.1; diamond 48 at stage 3 - 12 + 5 = 17 (24% of 72).
- Over 10 minutes: Вьюн is calculated at 19 casts for an average player (reserve 49) and 37 for a late one (97), the live limit is about 13 (reaching the ore and digging it out takes about 45 s per lap); in a row from a full vial 5, then once per 45 s (average) and 10, once per 22 s (late). Засыпь for a late player: 6 in a row, then once per 34 s, about 24 per 10 minutes. If there is too much Вьюн: search 6 -> 9 or the flag `vyun.cooldown`.
- Load: breadth-first search of at most 4000 nodes, at most 4 searches per tick per server. Lava: path cells are not taken within 1 block of lava and over a drop higher than 3 blocks (in the Nether there will be empty casts).
- Items from nothing: only the second growth of Сердце жилы, up to 32 ore blocks per 3 game days, about an hour (1 block per heart, once, with Fortune III). Засыпь places blocks only from the inventory, like a player. By time, Полоз is third after Путеводная Звезда and Звездопад; in items it is richer than nobody.

**Tests of Вьюн:**
- ore not unlocked - refusal without spending and without a lock; the search is charged exactly once on press; 5 s of road cost about 2.5 (tolerance 10%); nothing is spent after arrival;
- pre-check; cancelling does not refund; an empty search - a quarter; an ore behind stone is not selected;
- after refinement 2 an empty hand selects diamond at 40 blocks, not coal at 5;
- standing still - goes out after 15 s; эфир does not go negative; at most 4 searches per tick;
- Подпитка and Огрех change the search and the road equally; the effect list is unchanged.

**Tests of Сердце жилы:** a vein of 8 costs 17.5% of the reserve; crouching pulls one block for free; below the line at most 3 blocks and no heart; the flask returns to full pulling at line + 10%; no drop in creative; Амулет накопления does not pay the drop; player-placed blocks are not pulled and not charged.

**Tests of refinements:** refinement 1 requires stage 2, refinement 2 stage 3; each once; the powers read the union of the additions (the base item has no gold, after refinement 1 it has, no diamond until refinement 2); an unknown ore in the second hand spends no эфир and sets no lock.

**Test of the remainder rule:** refusal below the price of a ready event power, no refusal if it is on cooldown; does not affect Вьюн.

**Live play only:** whether the road is fair on the first attempt at stage 2; whether holding the ore in the second hand is convenient; readability of the "melting" part of the vial.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Полоз keys:

| What | Where |
|---|---|
| Item - ore mapping | `data/veldar/vyun/ores.json` |
| Search (6 / 8 / 12), road (0.5 or 0.375), path (32 or 48) | `PowerDef.params` uses `search_cost_low`, `search_cost_mid`, `search_cost_high`, `drain_per_s`, `max_path` and the stage 3 overrides |
| Ores of a step (stage, refinement) | `adds` list |
| Сердце жилы drop | `drip {share 0.025, trigger vein_block}`; below the line `weak_max_blocks 3`, no heart |
| Ore selection by the second hand | flag `vyun.pick_hand` |
| Cooldown of 60 s after arrival (off) | flag `vyun.cooldown` |
| No refinements (stage 3 unlocks all ores at once) | flag "stages only" |
