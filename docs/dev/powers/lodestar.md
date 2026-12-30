# Development notes: Lodestar (Путеводная Звезда), pendant

Implementation notes for Claude and developers, split from [powers/lodestar.md](../../powers/lodestar.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**General.**
- Channels («К огню», Поводырь) go through `ChannelService`: the price is charged at the start and returned on interruption. In `PowerDispatcher` the check order is: instance and conditions, admission, duplicate, dummy, stage, switch, combat silence, pre-check, cooldown, эфир, remainder rule, application. A refusal spends nothing and does not start the cooldown.
- Icons: Поводырь has one («За проводником»), Сполох has one (the arrow), «К огню» has none.
- Gifts (amethyst x16, Eye of Ender x3): their existence on 26.3 is to be checked against the jar before the code (not verified). Any gift is changed by a line in JSON.

**К огню** (step 0.2.13 «Канал и К огню», 1.2 steps; size M, addition S; no art).
- `ChannelService`, transfer to the Очаг, эфир 8 at the start of the channel and refund on interruption, ring and column made of particles (built: `channel/HearthPath`). The ring, sparks and rising sound go to the traveller only; the column and expanding amethyst seals at both ends go to nearby players (`level.sendParticles`).
- Damage interrupt: Fabric `AFTER_DAMAGE` `damageTaken` (after the shield, before armor and absorbers), item 2 of `CombatEvents.afterDamage`; kept before armor so that a hit on the Набат edge (after-armor amount zeroed) still interrupts.
- Check: an interruption by damage refunds the эфир and does not start the cooldown; refusal in another world and while the combat clock runs; with tier 2 the cooldown is 135 s. Measure in the 0.2 game: whether эфир is enough for «К огню» (8 out of 10-18) and how often «К огню» is pressed per player-hour (watch list: above one use per 6 minutes, cooldown 180 to 240 s or Поводырь 30 to 45 XP, both in JSON). No nerf before the games.

**Поводырь** (step 0.3.13 «Дымокур и Поводырь», 1.45 steps for both; size M; 1 icon).
- `ChannelService`; collecting the sneaking players with `getEntitiesOfClass(ServerPlayer, AABB)` with the time of continuous sneaking (a counter in `RuntimeState`); at completion each companion is paid in turn: `mana_per_companion 2` and `giveExperiencePoints(-n)` when `totalExperience >= n` (30 points); a companion the guide cannot pay in either stays behind (the same rule for both); `teleportTo(ServerLevel, x, y, z, Set<Relative>, yaw, pitch, true)` (verified).
- Cut first if 0.3 grows: Поводырь moves to 0.4 (0.6 steps).
- Check: not sneaking for 1.5 s or standing farther than 4 blocks - stays; not enough of the 30 points or of the 2 эфир - that companion stays; a hit on any participant breaks the channel without a cooldown; cancelling by releasing refunds the эфир.

**Destination picker** (G or crouch-X). The client requests one page of routes for the held artifact. The server replies with the common route, up to three owned routes and their private labels. A confirmed `veldar:lodestar_travel` packet carries the artifact UUID and an optional personal position. The server checks the main-hand grant, tuning, ownership, dimension, actual block, landing safety, combat and Ether. Common travel supports guides and volunteers. Personal travel is solo.

**Personal Hearths** (stable refinement ID `veldar:lodestar_anchor`). The first Hearth retains the original world fields, compass and group travel. Further placed Hearths belong to the placer. The `personal_hearths` list in HearthData holds each world position and its owner. The refinement enables personal travel and the bearing set with crouch-use. The legacy item binding supplies the solo Flare bearing when it still matches a registered Hearth. The vanilla Nether reserve rite is independent.

**Names.** The client sends the bounded name, artifact UUID, route kind and expected position in `veldar:hearth_name`. The player's persistent `hearth_names` attachment reads the old `second` field into its personal labels list. An empty name resets the label. Protocol 31 requires matching client and server builds.

**Сполох** (step 0.6.9 «Перекладные и Сполох»; size S-M; 1 icon).
- H via the dispatcher; a personal `veldar:hearth.flare` sound packet with volume 12; `GameEvent` for the sculk; a column of particles. The server sends a chevron of particles near the eyes of each eligible «Сбор» recipient for 60 s. The award radius is 192 blocks, or 288 with the stage III tuning `flare_gather_reach`. Sound recipients are selected separately within 192 blocks.
- The horn (256 blocks, once per 7 s) is verified against `data/minecraft/instrument/*_goat_horn.json`.
- Listeners: only the 3 nearest react to Сполох, not farther than 64; the next reaction of the same mob comes no sooner than after 10 s.
- Check: «Тревога» gives no arrow; those who heard it have no arrow while the combat clock runs; Сполох itself works for the guide while the combat clock runs.

**Refinements.** In the data each step (stage or refinement) has the `adds` list; the power reads the union of the additions of all received steps (lists are merged, for numbers the last unlocked one is taken). A refinement works only if the item stage is not lower than the required one. Refinement 1 («Насыщение», `refine_1`) is unlocked by a rite in step 0.4.8, refinement 2 («Вознесение», `refine_2`) in 0.6.10; refinements have no names of their own. Refinement numbers are approximate, the exact ones are set by the power itself.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". `forge: true` is not set on these three powers; `cost_scale_stage3` (+25%) of the Звезда powers touches only Сполох. Путеводная Звезда keys:

| What | Now |
|---|---|
| К огню | hold 2.5 s; column of 12 blocks 2 s before arrival; эфир 8; cooldown 180 s (tier 2: 135 s) |
| Поводырь | Invitation within 6 blocks, 1.5 s sneaking within 4 blocks, up to 3 companions. Each adds 0.5 s up to 4 s total and costs `mana_per_companion` (2) plus 30 experience points. |
| Сполох | volume 12 (about 192 blocks); «Тревога»: a mob targets a player within 24 blocks, or damage within 5 s; column of 16 blocks for 4 s; sculk within 16 blocks; arrow 60 s; эфир 11; cooldown 60 s |
| Малый сполох | volume 3 (about 48 blocks); cooldown 120 s; эфир 11; for a trio, a column of 8 blocks for 2 s; no arrow for the copy |
| Listeners to Сполох | 3 nearest, up to 64 blocks, 6 s of running, +30% speed, once per 10 s per mob |
