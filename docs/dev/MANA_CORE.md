# Development notes: Zapal (mana) core

Implementation notes for Claude and developers, split from [MANA_CORE.md](../MANA_CORE.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### Storage, calculation, packets

| Part | Decision |
|---|---|
| Запал | `AttachmentType<ManaState>` `veldar:mana`: `persistent(CODEC)` + `copyOnDeath()`; `ManaState(int centi)`, hundredths (100 = 1.00). No value = full reserve on first login. The pledge is recalculated on login from `GraveData` |
| Growth | attachment `veldar:mana_growth` (`ManaGrowth`): `hearthNamed`, starts of camp structures (up to 4, `long`), `crowns` (0-3), `anchor`, Крупицы (up to 10), Поминки marks; `persistent`, `copyOnDeath`. Rites write to chat and place a pinned Зарубка |
| Reserve and rate | `ManaRules.reserve(player)` = min(100, 10 + items + rites) - pledge; `.rate(player)` = 0.05 + 0.003 x full reserve, place, Второе дыхание. Items come from the cached `Loadout`; Очаг from `HearthData.point` (same world, `distanceSqr <= 24^2`) |
| Accrual | `VeldarScheduler.every(20)`: for online players with a not-full flask `centi += rate`, cap, cold zone, modifiers (removed and re-applied when the zone changes), fatigue. Spending, sleep and commands apply immediately |
| Packet | `ManaPayload(int centi, int maxCenti, int rateCentiPerSec, byte zone, byte flags)` clientbound, only to the player's own client, in `VeldarNetworking`. `zone` 0-3, `flags`: Второе дыхание open, «Ложе греет». Sent on login, respawn, world change (next to `CooldownService.resync`), on every spend and jump, on a change of rate and pledge, once per 100 ticks while the flask is not full. Not the attachment's `syncWith`: synchronization on respawn and world change was not checked |
| JSON | `PowerGrant`: `mana` (int), `mana_class` (`event` / `work` / `reaction` / `road`); `PowerDef.params`: `search_cost`, `drain_per_s`, `max_path`. The cost is computed in `ManaService.cost(ctx)` (Огрех +25%, Подпитка -15%, minimum 1, not above the reserve). No fields = cost 0 |
| Other | channels: `ChannelService`; admin: `/veldar mana <player>` (`set`, `add`, `full`, `reserve`) and `/veldar-dev mana ...`; one pass per second per player |

Order of checks on key press (`PowerDispatcher`): instance and conditions, access, twin, blank, stage, toggle, combat silence, effect pre-check, **cooldown, Запал, remainder rule**, application. The Вьюн pre-check counts the search plus the road on the longest path.

### Common settings in JSON

Numbers live in the JSON of the power and rite registry (reload with `/reload`) and are changed without code. These are common switches; the master cards keep only their own keys.
- `mana` (int) in a power entry: the Запал cost, `mana` = 0 disables the cost; `mana_class` (`event` / `work` / `reaction` / `road`): cost class.
- `cost_scale_stage3`: lever for stage 3 costs, +25%, if a late player gets too much (by default the costs are used as they are).
- `event_reserve`: remainder rule, work powers of the same loadout do not lower Запал below the cost of the cheapest ready event power.
- `reserve_gate`: reserve gates 30 and 60 for stage rites.
- `adds` on a step (stage or refinement): power add-ons. A power reads the union of the add-ons of all received steps: lists are combined, numbers are taken from the last unlocked step; a refinement works only if the item's stage is not lower than required. The «только ступени» flag disables refinements.
- `shards_enabled`: enables shards in rites (0.4). Gifts and the number of shards and ingots are changed in the rite JSON lines, shared by all masters.
- `forge: true` in a power entry: it can be struck with the Кресало ([MANA_ECONOMY.md](../MANA_ECONOMY.md), «Кресало»).

### Chill without vanilla icons

- `veldar:chill_*` modifiers on `MOVEMENT_SPEED`, `ATTACK_SPEED`, `BLOCK_BREAK_SPEED`, operation `ADD_MULTIPLIED_TOTAL`, via `addOrUpdateTransientModifier` and `removeModifier(Identifier)`: not saved. Hunger: `Player.causeFoodExhaustion(float)` once per second. Checked with javap 26.3.
- Shadows: `ChillOverlay`, six nested frames via `GuiGraphicsExtractor.fill`, color `0x4A6078`, strength from 18% to 55%, drawn before the hotbar.
- Sound: heavy breathing, not a heartbeat (the heartbeat means low health for the Железное Сердце). Placeholder `SoundEvents.PLAYER_BREATH` at pitch 0.7, not listened to.

### HUD: geometry

Width W and height H in GUI pixels, `cx = W / 2`; auto-scale at 1920x1080 gives 480x270, minimum 320x240. Vanilla (checked against the `Hud` bytecode): hotbar `cx-91, H-22` 182x22; second slot `cx-120, H-23` (on the right for a left-hander); right-hander's attack icon `cx+97..cx+114` (left-hander's `cx-113..cx-96`); armor cooldown row `cx+124, H-19` (shows only cooldowns of 10 s or more, otherwise work powers make it blink).

| Element | Rectangle | At 480x270 |
|---|---|---|
| Frame | `cx-130, H-38, 7x36` | x 110..116, y 232..267 |
| Fill | `cx-129, H-37, 5x34`, height `round(34 x Запал / reserve)` | x 111..115, y 233..266 |
| Sign row | first `cx-148, H-19`, step -18, wrap up by 18 at left edge 2 | x 92, 74, 56, 38, 20, 2 |

Gaps at 480x270: to the hotbar 32 pixels, to the right-hander's second slot 3, to the left-hander's attack icon 10, to the sign row 2. The chat field overlaps the flask while it is open: acceptable. Hooked in with `HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, id, ManaHud::extract)`, like `ArmorCooldownHud`. Colors: frame `0xFF2B1B10`, empty `0xFF3A2A20`, fill `0xFFE8913A` with top `0xFFFFD27A`, refusal `0xFFB83A2A`. Item tooltip: `ArtifactTooltip`, costs in descriptions: `MasterDescArgs`.

### Tests

**`ManaGameTest`** checks: reserve (birth value 10, each increment, cap 100, items only one's own and on the player, best of a master's items, access does not raise it, armor change trims Запал); rate (formula, Второе дыхание from 60 and not above 90% of the flask, Очаг x3 within 24 blocks and not at 25, not in another world, not during combat hours, places do not multiply); sensitivity (k at reserve 10, 24, 38, 49, 97, zones at 30%, 10% and 1 unit, effect list empty, 60 seconds without penalties, reactions not below 10%, «Вернуть» lower); rites (one-time or capped, camp once, a fourth Венец is not consumed, Крупица no more than 3 per day, Поминки not for a death from a player and not for one's own схорон); cost (spend only on success, message priority, double Z, a channel refunds on interruption, remainder rule); pledge (15% and 25%, not less than 3, not above 40%, recalculation on login); saving and packets (codec, logout and login without offline growth, `copyOnDeath`, death = 50% of the reserve, world change, the End; sleep: a real bed gives full Запал, a straw one and an early wake-up give nothing, the order of `isSleepingLongEnough()` and `EntitySleepEvents.STOP_SLEEPING` is to be checked; zero packets with a full flask over 10 s).

**Mutations for the verifier:** penalties without k; tier sum instead of the maximum; no channel refund; spend on refusal; offline growth; forgotten remainder rule; lost `copyOnDeath`; pledge not removed; rite applied twice.

**Client-side:** `ManaHud.rect(guiW, guiH)` and a unit test that it does not intersect the vanilla rectangles; screenshots at 480x270 and 320x240 (second slot, left-hander, underwater, mounted, 6 signs); F1 and spectator hide it.

**Live game only** (`CHECKLIST`): sleep until morning and refill, Очаг x3 by eye, readability of the flask and shadows, whether the cold is annoying, the «скупо» feel for the archer, whether Скок is too cheap.

### Size and versions

The core (attachment, rules, dispatcher, HUD, commands, tests) is size M, sensitivity S-M, reserve rites M; all together about 1.5-2 steps. The core, flask, Очаг and accounting are in 0.2; cold, Второе дыхание, camps and anchor in 0.3; power costs are wired to the core as the powers ship (0.2, 0.3, 0.6). Steps: [ROADMAP.md](../ROADMAP.md).
