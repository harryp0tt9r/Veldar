# Development notes: Great Serpent (Полоз), pickaxe

Implementation notes for Claude and developers, split from [powers/great_serpent.md](../../powers/great_serpent.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**Сердце жилы (0.2.10, together with the block node, Гул's копание 3x3 and Ров, 2.0 steps for the step: block node and vein 1.2, +0.05 for the vein drop, +0.4 for the 3x3 digging, +0.35 for Ров).** `PlayerBlockBreakEvents.AFTER`; `BlockBreaker` queue with `gameMode.destroyBlock`; ring of placed blocks (mixin M8, already in the plan).
- Drop: one price per pulled block inside the `BlockBreaker` vein job, `ManaService.drip(player, power, "vein_block")` (class П, share 0.025, see [../MANA_CORE.md](../MANA_CORE.md)); a block pulled beyond the one the player broke. A vein of 8 costs 7 x 2.5% = 17.5% of the reserve. Crouching takes one block and pays nothing. When `drip` returns «вполсилы» (below the line), the job pulls at most 3 blocks and skips the heart. No drop in creative or spectator. Quiet: no Ищейка call.
- For the second growth and the cap (beyond 1.0): `VeinData extends SavedData` with the cap, the expiry and the set of "second growth" positions, regrowth once a minute for hearts in loaded chunks. Size M without them, up to L with them. No art. Fallback if Сторожкий fails: Сердце жилы at stage 3 pulls the vein up to 16 blocks.

**Вьюн (implemented in 0.3.8, step [!], 1.2 steps).**
- `PowerKey.X` dispatches to `Bindweed`. Under `PathCrawler`'s existing admission limit, `BindweedSearch` picks the closest eligible ore in the spherical search radius. Discovery skips loaded chunk sections using palette checks and ranks them by minimum distance to the cast. The route and discovery both use `ServerChunkCache.getChunkNow`. `vyun/ores.json` defines the targets shown in the ore wheel. Stage and refinement parameters determine eligibility and tier pricing. The server validates the equipped artifact and ore when saving the personal preference, then validates the saved target again when X starts a search.
- The trail session lives in `RuntimeState`. The server scheduler checks the route and takes `ManaService.drain` every 10 ticks from activation. The search and the road both use the cost multiplier of `ManaHooks`. Refusal after finding a route uses its actual length for the estimate.
- `PathCrawler` checks walkable air, one-block steps, the world border and the loaded neighborhood for lava. For a known vein, the nearest reachable exposed face takes precedence. The fallback is a reachable barrier face toward that vein. The route length has a separate limit from the search radius.
- The live sign shows the 60-second ring and distance to the vein. The flask forecasts the next 10 seconds of upkeep. `BindweedVisualPayload` sends the bounded route and any progress to nearby clients. `ClientBindweed` shows the first two sparks immediately and follows the cells with a 50-tick reveal on the first wave. The front advances along new cells as the player progresses, and the revealed sparks hold their positions.
- The unload GameTest checks that losing a route chunk clears the trail before further drain. The estimate uses the nominal speed of 4.3 blocks per second.

**Сторожкий (0.6.8, together with Перепись).** `PlayerBlockBreakEvents.BEFORE/AFTER` (scan of neighbors, ring of the broken blocks with their original state); `ServerLevel.setBlock` with item consumption per the block's loot table; `getEntities` check per cell; H via the hand dispatcher. The remainder rule in `PowerDispatcher`. Size M, two sounds, no icon.

**Вьюн feedback and distances**

- The live sign shows the remaining time and the distance. Brief signs mark arrival, a reached barrier, an empty search or mined ore, unknown ore, a stopped trail or a wait. On barrier arrival the sign shows the number of blocks remaining. A fixed amber marker on the face points toward the ore and lingers for two seconds. Refusals, including insufficient Ether, use the bottom-left sign row. The arrival pass skips the road debit.
- The trail ends within 3.5 blocks of visible ore, within 1.8 blocks of a visible barrier face, on X, on failed payment, after 15 s without getting 2 blocks closer, after 60 s, beyond 64 blocks from the start, after more than 5 s without a pickaxe, or when the ore is taken. Death, world change and logout clear the trail and its signs. Ending the trail preserves the search charge and starts an 8 s lock.
- Remainder-rule message of Засыпь (Полоз has no event powers of his own, so it shows only with crystal copies of event powers in another item): «Засыпь: оставь эфир на Заслон (нужно 14).»
- Cap of Сердце жилы (if enabled): «жила не поддаётся: до утра».
- First drop into «вполсилы» per real hour (one action-bar line per power): «Сердце жилы: ниже черты, вполсилы».

**Calculation and safeguards.**

- Travel time = 1.2 x blocks / 4.3 s. Examples: iron 20 blocks at stage 2 - 6 + 2.8 = 8.8 (23% of entry); iron 32 - 6 + 4.5 = 10.5 (28%); gold 32 after refinement 1 - 12.5 (33%); iron 30 at stage 3 - 9.1; diamond 48 at stage 3 - 12 + 5 = 17 (24% of 72).
- Over 10 minutes: Вьюн is calculated at 19 casts for an average player (reserve 49) and 37 for a late one (97), the live limit is about 13 (reaching the ore and digging it out takes about 45 s per lap); in a row from a full vial 5, then once per 45 s (average) and 10, once per 22 s (late). Засыпь for a late player: 6 in a row, then once per 34 s, about 24 per 10 minutes. If there is too much Вьюн: search 6 -> 9 or the flag `vyun.cooldown`.
- Load: at most 4 admitted route and discovery searches per tick per server. The route visits at most 4,000 nodes per search. Discovery probes within the 32- or 48-block radius and skips sections outside the current best distance or without any eligible palette entry. Lava: path cells are not taken within 1 block of lava and over a drop higher than 3 blocks (in the Nether there will be empty casts).
- Items from nothing: only the second growth of Сердце жилы, up to 32 ore blocks per 3 game days, about an hour (1 block per heart, once, with Fortune III). Засыпь places blocks only from the inventory, like a player. By time, Полоз is third after Путеводная Звезда and Звездопад; in items it is richer than nobody.

**Tests of Вьюн:**
- ore not unlocked - refusal without spending and without a lock; the search is charged exactly once on press; 5 s of road cost about 2.5 (tolerance 10%); nothing is spent after arrival;
- pre-check and cancellation; an empty search takes a quarter; nearer ore behind stone wins and the trail ends at the barrier;
- a saved target restricts the result even with a different ore sample in the offhand; stage 3 reaches diamond at 40 blocks, while Auto can prioritize closer ore;
- ore just outside the discovery radius is excluded even when the route could reach its face; discovery ignores unloaded chunks;
- standing still - goes out after 15 s; эфир does not go negative; at most 4 searches per tick;
- Подпитка and Огрех change the search and the road equally; the effect list is unchanged.

**Tests of Сердце жилы:** a vein of 8 costs 17.5% of the reserve; crouching pulls one block for free; below the line at most 3 blocks and no heart; the flask returns to full pulling at line + 10%; no drop in creative; Амулет накопления does not pay the drop; player-placed blocks are not pulled and not charged.

**Tests of refinements:** refinement 1 requires stage 2, refinement 2 stage 3; each once; the powers read the union of the additions (the base item has no gold, after refinement 1 it has, no diamond until refinement 2); a saved ore that becomes unavailable spends no эфир and sets no lock.

**Test of the remainder rule:** refusal below the price of a ready event power, no refusal if it is on cooldown; does not affect Вьюн.

**Live play only:** whether the road is fair on the first attempt at stage 2; how quickly players can select a target in the ore wheel; readability of the "melting" part of the vial.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Полоз keys:

| What | Where |
|---|---|
| Ore targets and icons | `data/veldar/vyun/ores.json` |
| Search (6 / 8 / 12), road (0.5 or 0.375), radius and path (32 or 48) | `PowerDef.params` uses `search_cost_low`, `search_cost_mid`, `search_cost_high`, `drain_per_s`, `max_path`, `search_radius` and the stage 3 overrides |
| Ores of a step (stage, refinement) | `adds` list |
| Сердце жилы drop | `drip {share 0.025, trigger vein_block}`; below the line `weak_max_blocks 3`, no heart |
| Cooldown of 60 s after arrival (off) | flag `vyun.cooldown` |
| No refinements (stage 3 unlocks all ores at once) | flag "stages only" |

The visual renderer uses `veldar:bindweed_visual`. The ore wheel negotiates optional play channels within the `+protocol.4` handshake. The personal ore target uses a separate persistent player attachment. Saves without that attachment use Auto.
