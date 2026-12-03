# Development notes: Ether (Эфир) (mana) core

Implementation notes for Claude and developers, split from [MANA_CORE.md](../MANA_CORE.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### Storage, calculation, packets

| Part | Decision |
|---|---|
| Эфир | `AttachmentType<ManaState>` `veldar:mana`: `persistent(CODEC)` + `copyOnDeath()`; `ManaState(int centi)`, hundredths (100 = 1.00). No value = full reserve on first login. The pledge is recalculated on login from `DomovinaData` |
| Growth | attachment `veldar:mana_growth` (`ManaGrowth`): `etherRites` (four flags in the fixed order awakening, saturation, abyss, ascension; a rite needs the previous flag), starts of camp structures (up to 4, `long`), `anchor`, Частицы эфира (up to 10), Поминки marks; `persistent`, `copyOnDeath`. Rites write to chat and place a pinned Зарубка |
| Reserve and rate | `ManaRules.reserve(player)` = min(100, 10 + items + rites) - pledge; `.rate(player)` = 0.05 + 0.003 x full reserve, place, Второе дыхание. Items come from the cached `Loadout`; the x3 rate from `HearthData.point` (same world, `distanceSqr <= 24^2`) |
| Accrual | `VeldarScheduler.every(20)`: for online players with a not-full flask `centi += rate`, cap, cold zone, modifiers (removed and re-applied when the zone changes), fatigue. Spending, sleep and commands apply immediately |
| Obelisk drain | same once-per-second pass, also for players with a full flask: a player in survival or adventure within 6 blocks (same world) of a standing obelisk of `veldar-graves` loses `0.02 x Rп` (full reserve, as drops), floored at 0; several obelisks do not stack. Skipped for: creative and spectator, a player inside the Свеча quiet circle, a player whose main hand holds the Гул Земли shovel (the owner of that loadout). No noise-bus post (silent for Ищейка). A per-player flag sends «Обелиск тянет эфир.» once on entering the radius. The drained Ether is simply gone; from 0.3 the zone logic may then push into Озноб |
| Packet | `ManaPayload(int centi, int maxCenti, int rateCentiPerSec, byte zone, byte flags)` clientbound, only to the player's own client, in `VeldarNetworking`. `zone` 0-3, `flags`: Второе дыхание open, «Ложе греет». Sent on login, respawn, world change (next to `CooldownService.resync`), on every spend and jump, on a change of rate and pledge, once per 100 ticks while the flask is not full. Not the attachment's `syncWith`: synchronization on respawn and world change was not checked |
| JSON | `PowerGrant`: `mana` (int), `mana_class` (`event` / `work` / `reaction` / `road` / `drip`); `PowerDef.params`: `search_cost`, `drain_per_s`, `max_path`; per power `drip {share, trigger}` or `drip {per_second_share, scale}` (section «Drops»). The cost is computed in `ManaService.cost(ctx)` (Огрех +25%, Подпитка -15%, minimum 1, not above the reserve). No fields = cost 0 |
| Other | channels: `ChannelService`; admin: `/veldar mana <player>` (`set`, `add`, `full`, `reserve`) and `/veldar-dev mana ...`; one pass per second per player |

Order of checks on key press (`PowerDispatcher`): instance and conditions, access, twin, blank, stage, toggle, combat silence, effect pre-check, **cooldown, Эфир, remainder rule**, application. The Вьюн pre-check counts the search plus the road on the longest path.

### Common settings in JSON

Numbers live in the JSON of the power and rite registry (reload with `/reload`) and are changed without code. These are common switches; the master cards keep only their own keys.
- `mana` (int) in a power entry: the Эфир cost, `mana` = 0 disables the cost; `mana_class` (`event` / `work` / `reaction` / `road` / `drip`): cost class.
- `cost_scale_stage3`: lever for stage 3 costs, +25%, if a late player gets too much (by default the costs are used as they are).
- `event_reserve`: remainder rule, work powers of the same loadout do not lower Эфир below the cost of the cheapest ready event power.
- `reserve_gate`: reserve gates 30 and 60 for stage rites.
- `ether_rites`: per rite (four entries) the reserve gain (8 / 6 / 6 / 6), the hold time (10 s, 15 s for rites 3 and 4), the offering and the structure pattern; the pattern is one description shared by the check, the item tooltip plan, the chat plan (before 0.5) and the Изборник multiblock page (from 0.5).
- `obelisk_drain.share` 0.02 and `obelisk_drain.radius` 6: the obelisk drain (share 0 switches it off).
- `adds` on a step (stage or refinement): power add-ons. A power reads the union of the add-ons of all received steps: lists are combined, numbers are taken from the last unlocked step; a refinement works only if the item's stage is not lower than required. The «только ступени» flag disables refinements.
- `shards_enabled`: enables shards in rites (0.4). Gifts and the number of shards and ingots are changed in the rite JSON lines, shared by all masters.
- `drip.line_share` 0.30, `drip.wake_share` 0.10, `drip.enabled` true: global switches of the drop class (section «Drops»).
- `forge: true` in a power entry: it can be struck with the Амулет возобновления ([MANA_ECONOMY.md](../MANA_ECONOMY.md), «Амулет возобновления»).

### Chill without vanilla icons

- `veldar:chill_*` modifiers on `MOVEMENT_SPEED`, `ATTACK_SPEED`, `BLOCK_BREAK_SPEED`, operation `ADD_MULTIPLIED_TOTAL`, via `addOrUpdateTransientModifier` and `removeModifier(Identifier)`: not saved. Hunger: `Player.causeFoodExhaustion(float)` once per second. Checked with javap 26.3.
- Shadows: `ChillOverlay`, six nested frames via `GuiGraphicsExtractor.fill`, color `0x4A6078`, strength from 18% to 55%, drawn before the hotbar.
- Sound: heavy breathing, not a heartbeat (the heartbeat means low health for the Железное Сердце). Placeholder `SoundEvents.PLAYER_BREATH` at pitch 0.7, not listened to.

### HUD: geometry

Width W and height H in GUI pixels, `cx = W / 2`; auto-scale at 1920x1080 gives 480x270, minimum 320x240. Vanilla (checked against the `Hud` bytecode): hotbar `cx-91, H-22` 182x22; second slot `cx-120, H-23` (on the right for a left-hander); right-hander's attack icon `cx+97..cx+114` (left-hander's `cx-113..cx-96`); armor cooldown row `cx+124, H-19` (shows only cooldowns of 10 s or more, otherwise work powers make it blink).

| Element | Rectangle | At 480x270 |
|---|---|---|
| Frame | `cx-130, H-38, 7x36` | x 110..116, y 232..267 |
| Fill | `cx-129, H-37, 5x34`, height `round(34 x Эфир / reserve)` | x 111..115, y 233..266 |
| Sign row | first `cx-148, H-19`, step -18, wrap up by 18 at left edge 2 | x 92, 74, 56, 38, 20, 2 |

Gaps at 480x270: to the hotbar 32 pixels, to the right-hander's second slot 3, to the left-hander's attack icon 10, to the sign row 2. The chat field overlaps the flask while it is open: acceptable. Hooked in with `HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, id, ManaHud::extract)`, like `ArmorCooldownHud`. Colors: frame `0xFF2B1B10`, empty `0xFF3A2A20`, fill `0xFFE8913A` with top `0xFFFFD27A`, refusal `0xFFB83A2A`. Item tooltip: `ArtifactTooltip`, costs in descriptions: `MasterDescArgs`.

### Drops (passives pay by the drop)

Rules for the player: [MANA_CORE.md](../MANA_CORE.md), «Что платит эфир», «Пассивки».

- **Call.** `ManaService.drip(ctx, trigger)` returns paid or вполсилы (the caller applies the weaker mode). The price is the share of the full reserve `Rп` (before the pledge) in hundredths: `price = share x Rп x 100`, fractional values are fine because Эфир is stored as `centi`. Road: `per_second_share x Rп x (bonus - 0.10) / scale` per second, settled once a second in the existing pass; zero at or below +10%.
- **Line.** `L = max(drip.line_share x R, remainder rule)`, where `R` is the effective reserve (minus the pledge) and the remainder rule is the price of the cheapest ready event power of the loadout or one reaction. A drop is paid only if Эфир after paying stays at or above `L`; otherwise the passive is вполсилы and pays nothing.
- **State.** Per player per power a flag `full/weak` with hysteresis: it goes weak at the first refused drop and returns to full when Эфир reaches `L + drip.wake_share x R`. Kept in memory, recomputed on login.
- **Never refused, never a cooldown, never cold.** A drop cannot put the flask below the line, so it cannot cause cold or call a Мара. `drip` is never called from a death-save node (Набат edge, Порука rescue, Вернуть), a warning or a hook that another power triggers. Creative and spectator pay nothing.
- **Own acts only.** Triggers are the owner's own hit, arrow, landing, step, swing or vein; the only exception is the chest rider (`iron_heart.heavy_hit`, a mob's hit taken, lock 30 ticks). A hit by a player never triggers or softens anything. Helpers do not touch drops: Амулет накопления, Подпитка, Огрех and Амулет возобновления skip the `drip` class; a crystal copy of a passive pays the same share.
- **Tell.** A drop is silent for Ищейка (it never posts to the noise bus). The tell: a spark in the master's dust colour, the master's sound at low volume (8 blocks), a tick on the flask. The first drop into вполсилы per power per real hour prints one action-bar line («Сухота: ниже черты, вполсилы»). No vanilla effects or icons.
- **Packets.** Drops are coalesced: at most one `ManaPayload` per second from drops, in addition to the existing rules.
- **Accounting.** `/veldar mana stats` shows spend per power and time вполсилы per master. Target after 0.2: under 10% of active time вполсилы for every master.
- **Cost-class table in the Russian doc** is А event, Б work, Р reaction, Д road, П passive (by the drop), 0 free; `mana_class` `drip` is П, a power with `mana` = 0 and no `drip` is class 0.

### Tests

**`ManaGameTest`** checks: reserve (birth value 10, each increment, cap 100, items only one's own and on the player, best of a master's items, access does not raise it, armor change trims Эфир); rate (formula, Второе дыхание from 60 and not above 90% of the flask, Очаг x3 within 24 blocks and not at 25, not in another world, not during combat hours, places do not multiply); sensitivity (k at reserve 10, 24, 38, 49, 97, zones at 30%, 10% and 1 unit, effect list empty, 60 seconds without penalties, reactions not below 10%, «Вернуть» lower); Ether rites (fixed order, each once per player; a rite out of order does nothing; moving more than 3 blocks or damage during the hold breaks it and spends nothing; the structure check for each of the four; a built structure serves a second player once; the offering is spent only on completion; no Ether refill) and other sources (camp once, Частица эфира no more than 3 per day, Поминки not for a death from a player and not at one's own obelisk, once per obelisk and once per real day per person); obelisk drain (2% of Rп per second within 6 blocks, owner too, several obelisks do not stack, floor at 0, not in creative or spectator, not inside the Свеча circle, not with the shovel in the main hand, one message on entering, no noise-bus post); cost (spend only on success, message priority, double Z, a channel refunds on interruption, remainder rule); pledge (15% and 25%, not less than 3, not above 40%, recalculation on login); saving and packets (codec, logout and login without offline growth, `copyOnDeath`, death = 50% of the reserve, world change, the End; sleep: a real bed gives full Эфир, a straw one and an early wake-up give nothing, the order of `isSleepingLongEnough()` and `EntitySleepEvents.STOP_SLEEPING` is to be checked; zero packets with a full flask over 10 s).

**Drops** (in `ManaGameTest` or a separate `DripGameTest`): Эфир never goes below the line from drops; the remainder rule raises the line; wake at line + 10% of the effective reserve (and no flicker around the line); no drop in creative or spectator; no drop from a player hit; Амулет накопления does not pay a drop; a drop never refuses a death save or a warning; coalescing (at most one packet per second); `/veldar mana stats` counts spend and time вполсилы.

**Mutations for the verifier:** a drop below the line; missing hysteresis (flicker); a drop charged on a PvP trigger; a drop that refuses a death save; penalties without k; tier sum instead of the maximum; no channel refund; spend on refusal; offline growth; forgotten remainder rule; lost `copyOnDeath`; pledge not removed; rite applied twice; Ether rite accepted out of order; obelisk drain stacked for two obelisks; obelisk drain in the Свеча circle.

**Client-side:** `ManaHud.rect(guiW, guiH)` and a unit test that it does not intersect the vanilla rectangles; screenshots at 480x270 and 320x240 (second slot, left-hander, underwater, mounted, 6 signs); F1 and spectator hide it.

**Live game only** (`CHECKLIST`): sleep until morning and refill, Очаг x3 by eye, readability of the flask and shadows, whether the cold is annoying, the «скупо» feel for the archer, whether Скок is too cheap.

### Size and versions

The core (attachment, rules, dispatcher, HUD, commands, tests) is size M, sensitivity S-M, reserve rites M; all together about 1.5-2 steps. The core, flask, Очаг, the first Ether rite (structure check +0.3 in step 0.2.5), the obelisk drain (0.15 in step 0.2.7) and accounting are in 0.2; cold, Второе дыхание, camps and anchor in 0.3; rites 2 and 3 in 0.4.7 (+0.6); rite 4 in 0.6.11 (0.4); power costs are wired to the core as the powers ship (0.2, 0.3, 0.6). The drop class adds size M 0.6 to step 0.2.2 (0.2.2 becomes 1.6 steps); the hook of each passive is counted in the step of its power. Steps: [ROADMAP.md](../ROADMAP.md).
