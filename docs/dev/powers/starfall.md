# Development notes: Starfall (Звездопад), boots

Implementation notes for Claude and developers, split from [powers/starfall.md](../../powers/starfall.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**Common.**
- Ordinary Падучие and other short marks live only in server memory and are drawn with particles once every 10 ticks: not blocks and not entities, a server crash erases them. Limit of 64 marks per player and 256 per server, particle density drops when more than 6 players are nearby.
- No power applies a vanilla effect; an autotest checks that the effect list of the player and of the target is unchanged.
- The enemy for rings and arcs is determined by the shared node `CanAffect`: a mob of type `Enemy`, not from the tag `#veldar:bosses`. Велдар is an ordinary zombie by type, so he is a boss by tag.
- Launching a player by velocity: the client is authoritative over movement, so the velocity reaches a friend delayed by ping. Risk of "moved too quickly" for the bounce and for Скок: a game test on lag.
- Tooltip budget: at most 3 lines and 4 numbers per power; Подхват with its six rules does not fit yet.
- Signs: Подхват has one («Падучих: N»), Скок has none, Звёздная дорога has a pinned-star count; at most 6 signs in a row.

**Подхват** (step 0.2.8 «След и Подхват», 1.55 steps for both; size M, the star drop is +0.05; one of the four 0.2 hooks with an error cost of "death or loss of items", done in the first half).
- `ALLOW_DAMAGE` cancels `FALL` and `STALAGMITE`; `fallDistance` is measured on the owner every tick; the Падучие are stored in trail memory. The landing is always painless, whatever the flask holds.
- Drop for the ring and the Падучая in the landing handler through the core ([dev/MANA_CORE.md](../MANA_CORE.md)): triggers `landing_small` (5% of the full reserve) and `landing_big` (9%). Below the line the handler cancels the damage only: no ring, no Падучая. The drop is skipped for Скок landings (the star is inside Скок's 6 Эфир) and for bounces on any Падучая (free for everyone). Амулет накопления does not pay it.
- For a player above a Падучая the server resets the fall in advance (`resetFallDistance`) and sets the velocity (`setDeltaMovement`, then a `ClientboundSetEntityMotionPacket` sent straight to him: in 26.3 `syncVelocity` is a field read a tick late, not a call), so ping cannot get the friend smashed. The throw starts up to a tick of fall above the pad, so the real apex is above the formula's (the measured range is in the Russian card, accepted 26.10). While the "tossed up" mark is alive, `fallDistance` is zeroed every tick.
- Mace cap: damage mixin M3 on the damage helpers `getDamageAfterArmorAbsorb` / `getDamageAfterMagicAbsorb` (`LivingEntityMixin`, 0.2.4: the after-armor amount exists only there in 26.3), type `mace_smash`, the target is a player; the cap applies after armor; the mace formula was verified from the bytecode of `MaceItem.getAttackDamageBonus`. The ring target goes through `CanAffect`.
- Autotests: a mace hit on a player deals at most 10; the bounce chain breaks at 2.34; a bounce on a lagging client; Подхват on Велдар is refused (boss by tag). Drop: a small landing pays 5% and a big one 9%; below the line no ring and no Падучая, the landing stays painless (also with an empty flask); a Скок landing pays no extra drop; a bounce is free.

**Скок** (step 0.3.11 «Вешки и Скок», 0.85 for both; size S).
- Z shares the regular dispatcher's payment and lock. `CatchFall` sends the velocity via `setDeltaMovement` and `ClientboundSetEntityMotionPacket`, marks the vanilla impulse for safe landing, and uses accepted movement after the bundled ping is acknowledged. Movement sent before the client saw the impulse cannot settle the flight.
- A confirmed landing consumes the paid flight once. It places one ordinary small Падучая and adds the ring at the usual 5-block threshold. A bounce from an existing Падучая takes priority and ends the paid flight. Teleport, world change, death and leaving clear the flight.
- Success uses the gold takeoff arc, wind and the existing Падучих sign on landing. Refusal and lock feedback use the compact sign row.
- The unobstructed airborne calculation uses 1.5 forward and 1.0 up for about 15 blocks of travel and a 5.92-block apex. A grounded client's first movement tick applies surface friction. A ground start uses 2.345 forward to reach the same range on a normal surface.
- Only in live play: whether Скок is too cheap.

**Звёздная дорога** (0.6.3).
- H uses the normal stage-III dispatch and the existing grant of 11 Ether and 200 ticks. `StarRoadData` saves coordinates and expiration in overworld game ticks. Base pins and legacy coordinate-only entries are permanent. At three pins the base placement refuses. With `star_road_timed_pins`, new pins last ten minutes and the fourth replaces the oldest. Pinned and ordinary limits are independent.
- In the base mode, aim from an owned pin and press jump in the sounding boots. The displayed arc previews the target. With `star_road_bounce`, ordinary pads made in stage III boots last ten minutes and the `CatchFall` bounce checks the genuine stage-III entry and its access list before selecting the nearest other star of the same placer. One checked arc runs for 24 ticks with the tossed mark active. The existing step payload interpolates the camera on the client.
- The server checks both stars and access during the flight and validates the swept standing-player volume before each correction. A refused launch uses the normal bounce.
- `StarRoadChunkGameTest` covers H, save compatibility, expiration, access, combat, foreign stars and unsafe landing. `ThirdMovementClientGameTest` covers the fall trigger, camera, two collision cases, a midflight obstruction and an ordinary bounce.

**Эфир balance.** Скок over a greedy 10 minutes: 28 jumps for an average player, 57 for a late-game player. «Заронить» (11, lock 10 s) for a late-game player: 8 in a row, then once every 27 s. By time Звездопад is second after Путеводная Звезда; it enriches no one with items.

**Зарница:** sound volume 12 (about 192 blocks), as for Сполох; the other master powers are not audible beyond 48 blocks.

**Tunings:** each step (stage or tuning) has a list of additions `adds` in the data; a power reads the union of the additions of all steps obtained (lists are added together, for numbers the last unlocked one is taken). A tuning works only if the item's stage is not lower than required.

### Settings

Key names are defined only for a few flags; the rest are numbers in the JSON. Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON".

| What | Now |
|---|---|
| Подхват: landing from, blocks | 5 (small Падучая), 10 (large) |
| Ring | radius 1.0 + 0.2 per block (up to 5); knockback 0.4; damage 0.4 per block above 4 (up to 6) |
| Падучая | 2 min small, 4 min large, 10 min with bounce tuning; 3 ordinary, 3 pinned |
| Подхват drop | `landing_small` share 0.05, `landing_big` share 0.09 of the full reserve (1.2 and 2.2 at reserve 24) |
| Bounce | threshold 3 blocks; 0.5 + 0.03 per block (up to 1.1); once per 1 s; the "tossed up" mark +1 s (up to 6 s) |
| Mace on a player | at most 10 damage |
| Скок | `forward_speed: 1.5`, `ground_forward_speed: 2.345`, `up_speed: 1.0` and `silent_in_combat: true` in `power/leap.json`. The grant holds 6 Ether and a 120-tick lock. |
| Звёздная дорога | one link up to 24 blocks in 0.6.3; «Заронить» up to 24 blocks,  Эфир 11; lock 10 s |
| Combat clock | 10 s after a hit on a player |
