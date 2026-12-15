# Development notes: Ether (Эфир) (mana) core

Implementation notes for Claude and developers, split from [MANA_CORE.md](../MANA_CORE.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### Storage, calculation, packets

| Part | Decision |
|---|---|
| Эфир | `AttachmentType<ManaState>` `veldar:mana`: `persistent(CODEC)` + `copyOnDeath()`; `ManaState(int centi)`, hundredths (100 = 1.00). No value = full reserve on first login |
| Growth | attachment `veldar:mana_growth` (`ManaGrowth`): `etherRites` (four flags in the fixed order awakening, saturation, abyss, ascension; a rite needs the previous flag), starts of camp structures (up to 4, `long`), `anchor`, Частицы эфира (up to 10), Поминки marks; `persistent`, `copyOnDeath`. Rites write to chat and place a pinned Зарубка |
| Reserve and rate | `ManaRules.reserve(player)` = min(100, 10 + items + growth); `.rate(player)` = 0.05 + 0.003 x reserve, place, Второе дыхание. Items give +3 per tier for the best owned master on the player and +3 per qualifying worn armor slot. The x3 rate from `HearthData.point` (same world, `distanceSqr <= 24^2`) |
| Accrual | `VeldarScheduler.every(20)`: for online players with a not-full flask `centi += rate`, cap, cold zone, modifiers (removed and re-applied when the zone changes), fatigue. Spending, sleep and commands apply immediately |
| Obelisk drain | same once-per-second pass, also for players with a full flask: a player in survival or adventure within `obelisk.drain_radius` blocks (same world) of a standing obelisk of `veldar-graves` loses `share x R` per second, floored at 0. The share is picked from `obelisk.drain_share_by_power` by the power in the obelisk record (module query) and by nothing else: every obelisk has power 100 until flowers act (FRESH, OPEN and a young ROOTED alike: the first band), a ROOTED one drains by the band of its current power, a MEMORIAL has power 0 and drains nothing. Several obelisks do not stack: one share applies, the largest. All `obelisk.*` keys live in one place, [MASTER_POWERS.md](MASTER_POWERS.md), «Death graves (veldar-graves, the obelisk)»; the numbers: [MANA_CORE.md](../MANA_CORE.md), «Обелиск смертника тянет эфир». Skipped for: creative and spectator, a player inside the Свеча quiet circle, a player whose main hand holds the Гул Земли shovel (the owner of that loadout), everyone within 3 blocks of the obelisk while a Поминки candle burns. No noise-bus post (silent for Ищейка). On entering the radius (at most once per 60 s per player) the player gets a low sound and a short particle trail from him to the obelisk; no text line (rule of 27.10: no text notices where an icon, effect or sound can do). The drained Ether is simply gone; from 0.3 the zone logic may then push into Озноб |
| Packet | `ManaPayload(int centi, int maxCenti, int rateCentiPerSec, byte zone, byte flags)` clientbound, only to the player's own client, in `VeldarNetworking`. Since 0.3.5 `zone` carries the actual cold zone 0-3. `flags` (`ManaPayload.FLAG_*`): 1 spent (the payload follows a spend, drop or drain), 2 active «Ложе греет», 4 Второе дыхание open (the unlock flag remains set at and above 90% fill), 8 drip (the coalesced drop message, the flask's «тик платы»), 16 Очаг x3 applies now. Sent on login, respawn, world change (next to `CooldownService.resync`), on every spend and jump, on a change of rate/zone/warm state, once per 100 ticks while the flask is not full. The wire record and codec did not change in 0.3.5 |
| JSON | `PowerGrant`: `mana` (int), `mana_class` (`event` / `work` / `reaction` / `road` / `drip`); `PowerDef.params`: `search_cost`, `drain_per_s`, `max_path`; per power `drip {share, trigger}` or `drip {per_second_share, scale}` (section «Drops»). The cost is computed in `ManaService.cost(ctx)` (Огрех +25%, Подпитка -15%, minimum 1, not above the reserve). No fields = cost 0 |
| Recall price | «Призыв» (player rules: [MANA_CORE.md](../MANA_CORE.md), «Что платит эфир»; checks, hooks and the other keys: [MASTER_POWERS.md](MASTER_POWERS.md), «Recall (Призыв)»). Not a power: no `PowerGrant` row, no `PowerDispatcher` path. Price keys in the `recall` block of `power_rules.json`: `mana` 12 and `cooldown_ticks` 2400 (tier 2 cut by the shared `memory_tier` 2 / `memory_factor` 0.75: 1800). `ManaService.spend(player, recall.mana)` runs after the delivery and only on success (item delivered); every refusal of the order of checks, a full inventory included, spends nothing. `recall` is not in the `event_reserve` set and does not raise the drip line: the remainder line of a stage-2 player ignores it. No amulet, Подпитка, Огрех or crystal copy touches it (the Амулет накопления does not top it up). The cooldown is a persistent player attachment `veldar:recall` holding the ready game time, not `CooldownService` (its map is pruned on leave): it survives death and relog. Tests: charge on success only; nothing spent on each refusal; the remainder line of a stage-2 player ignores `recall`; death and relog keep the cooldown; tier 2 gives 1800 ticks |
| Other | channels: `ChannelService`; admin: `/veldar mana <player>` (`set`, `add`, `full`, `reserve`) and `/veldar-dev mana ...`; one pass per second per player |

**Veladium armor (0.4.4).** `ManaRules.veladiumPieces` counts the four armor slots. Each stack must be in its `PowerSlot`. An issued armor master follows its live registry owner. Crafted veladium in an artifact frame follows the owner in `ArtifactData`. The equipment event updates the reserve and clamps current Ether as needed. Completed player crafts of the four pieces gain a smith notch. Result slot pickup marks the delivered stack. Shift-click marks the copy that goes into the inventory. An unsuccessful transfer leaves the preview unchanged. The armor predicate also works after adding a notch.

Order of checks on key press (`PowerDispatcher`): instance and conditions, access and item validity, stage, toggle, combat silence, effect pre-check, **cooldown, Эфир, remainder rule**, application. Before searching, Вьюн checks the search price. Once it finds a target, it checks that the flask covers the search and the estimated cost of the actual route before taking payment.

### Common settings in JSON

Numbers live in the JSON of the power and rite registry (reload with `/reload`) and are changed without code. These are common switches; the master cards keep only their own keys.
- `mana` (int) in a power entry: the Эфир cost, `mana` = 0 disables the cost; `mana_class` (`event` / `work` / `reaction` / `road` / `drip`): cost class.
- `cost_scale_stage3`: lever for stage 3 costs, +25%, if a late player gets too much (by default the costs are used as they are).
- `event_reserve`: remainder rule, work powers of the same loadout do not lower Эфир below the cost of the cheapest ready event power.
- `reserve_gate`: reserve gates 30 and 60 for stage rites.
- `ether_rites`: per rite (four entries) the reserve gain (8 / 6 / 6 / 6), the hold time (10 s, 15 s for rites 3 and 4), the offering and the structure pattern; the pattern is one description shared by the check, the item tooltip plan, the chat plan (before 0.5) and the Изборник multiblock page (from 0.5).
  - Saturation uses a 3×3 stone brick rim (radius 1), with a block from `#veldar:svetets` above each corner. The offering is collected from item entities in the central water source. The GameTest datapack adds a lantern to that block tag as a fixture.
  - Abyss uses a 5×5 deepslate brick ring (radius 2) and spends the offering from the player's inventory. The sculk catalyst emits level 6, so the rite measures incoming light at its position with the catalyst's own emission excluded. The limit is 3 and the catalyst must be strictly below Y = −16.
- Obelisk drain keys (`obelisk.drain_radius`, `obelisk.drain_share_by_power`, `obelisk.drain_period`; shares of 0 switch it off): [MASTER_POWERS.md](MASTER_POWERS.md), «Death graves (veldar-graves, the obelisk)». They are kept there only, not repeated here.
- `adds` on a step (stage or refinement): power add-ons. A power reads the union of the add-ons of all received steps: lists are combined, numbers are taken from the last unlocked step; a refinement works only if the item's stage is not lower than required. The «только ступени» flag disables refinements.
- `shards_enabled`: enables shards in rites (0.4). Gifts and the number of shards and ingots are changed in the rite JSON lines, shared by all masters.
- `drip.line_share` 0.30, `drip.wake_share` 0.10, `drip.enabled` true: global switches of the drop class (section «Drops»).
- `forge: true` in a power entry: it can be struck with the Амулет возобновления ([MANA_ECONOMY.md](../MANA_ECONOMY.md), «Амулет возобновления»).

### Chill without vanilla icons

- Zones come from `ManaRules.coldZone`: exact 30% and 10% belong to the warmer zone, exactly 1.00 Ether is not void. `ChillService` scales every penalty by `k = clamp((fullReserve - 15) / 35, 0, 1)`; reserve <= 15, creative, spectator, death and «Ложе греет» suppress penalties and the paid-power refusal but keep the payload zone. The warm timer lasts 1200 ticks after respawn and a successful stage rite and is transient.
- `veldar:chill_*` modifiers on `MOVEMENT_SPEED`, `ATTACK_SPEED`, `BLOCK_BREAK_SPEED`, operation `ADD_MULTIPLIED_TOTAL`, via `addOrUpdateTransientModifier` and `removeModifier(Identifier)`: not saved and replaced rather than accumulated. Hunger: `Player.causeFoodExhaustion(float)` once per second. Void rejects paid powers before debit/cooldown. No Veldar code sets `ticksFrozen` or deals freezing damage; powder snow and leather armor keep their vanilla behaviour.
- Shadows: `ChillOverlay` is attached after `VanillaHudElements.MISC_OVERLAYS` and performs one full-screen `GuiGraphicsExtractor.blit(RenderPipelines.GUI_TEXTURED, minecraft:textures/misc/powder_snow_outline.png, ..., ARGB.white(alpha))`. Base alpha is 0.18/0.35/0.55 for chill/frost/void, multiplied by `max(0.35, k)`; void breathes over 60 ticks unless `hud.reduce_motion` is set. It does not invoke the private vanilla `Hud.extractTextureOverlay` and does not add a texture.
- Sound: `SoundEvents.PLAYER_BREATH` at pitch 0.7 every 160/100/60 ticks by zone, volume 0.20 or 0.35 in void. Known minor: static `ChillOverlay.ticks` is not reset on disconnect, so breath scheduling and the void pulse phase carry across connections.
- Second wind is derived from full reserve, not persisted: `second_wind.threshold` 60, `.mult` 1.2, `.fill_below` 0.9 in the existing `PowerRules` JSON. The multiplier applies strictly below 90% fill and the rate uses `max(Hearth, 1.2)`. `ManaStats` records cold seconds only during combat and `/veldar mana stats` reports them by zone plus their percentage of combat seconds for the current server run.

### HUD: drop gauge

Rules and look for the player: [MANA_CORE.md](../MANA_CORE.md), «HUD: флакон в правом нижнем углу». The gauge keeps the name «флакон» (the word «капля» already names the passive payment); code names keep `mana`: class `ManaHud`, element id `veldar:mana_gauge`. All numbers below are design values, not run in game.

**Geometry.** GUI px; W, H = `guiWidth()`, `guiHeight()`; `cx = W / 2`; designed for H 240-270, W 320-480 (auto-scale at 1920x1080 gives 480x270, minimum 320x240). Vanilla rects (checked against the `Hud` bytecode): hotbar `cx-91, H-22` 182x22; second slot `cx-120, H-23` (on the right for a left-hander); right-hander's attack icon `cx+97..cx+114` (left-hander's `cx-113..cx-96`); armor cooldown row `cx+124, H-19` (only cooldowns of 10 s or more).

| Element | Rule |
|---|---|
| Drop | bottom-right corner, rect x = W-20, y = H-28, 18x26 (2 px from the right and bottom edges); glass interior 14x22 |
| Fill | bottom-up by area, light blue to blue (see Palette): the level row comes from an area table built from the sprite mask (the committed mask gives 10/30/50/70/90% at rows 3/6/9/12/17 of 22, pinned by `HudPureChecks`); the same table places every mark below |
| «Черта» 30% | full-width engraved line across the glass |
| 10% | half-width line |
| Quarters 25/50/75% | 2 px ticks on the inner rim only, never across the liquid |
| Remainder tick | 3 px tick outside the left rim at the height of the cheapest ready event price (by the area table) |
| Number text | left of the drop, right-aligned at x = W-24, text top y = H-28 (above the open chat bar). Default view up to 44 px wide (`ManaHudLayout.TEXT_UNITS_W`; widest string «99.9/100»: digits 6 px, «/» 6, «.» 2); percent view up to 24 px (`TEXT_PERCENT_W`). Footprint with the drop 66x26 (46x26 with percent). At W 320 the default number touches the attack icon even 1 px from the drop, so `ManaHudLayout.layout` puts it above the drop (zone `W-46, H-37`, 44x9); the percent still fits beside it 1 px from the drop |
| Sign row | left of the hotbar, first at `cx-148, H-19`, step -18, up to 6, wraps up by 18 at left edge 2; it never meets the gauge |
| Armor cooldown row | `ArmorCooldownHud.layout` treats the gauge footprint as blocked and wraps up by 18: with the default number 1 icon per row beside the gauge at W 427, 2 at 480 (with percent 2 and 3); at W 320 the default number sits above the drop, so the first icon stays at y = H-19 and the next ones go up to y = H-55 (with percent the whole row lifts to H-55) |

**Automatic ability feedback.** Show success, refusal, waiting and completion only as icons in the bottom-left sign row. Use that row for a brief timer or a number when the state needs one. Action bars, titles, toasts and unsolicited chat are unavailable for this feedback. Explicit commands use their command UI and diagnostics use logs. `PowerDispatcher` routes Вьюн and Подколодная through their signs, including access and stage refusals, mana shortfalls and cooldown. World effects and the live Ether gauge continue to reflect gameplay.

**Text.**
- Cream `FFF1D6` with a 1 px `1A120B` outline (4 offset draws, no shadow): readable on any background. Digits 7 rows inside the 9 px line, 6 px advance.
- Modes: units (default) «14.6/67», percent «21%», off.
- **Units view.** `centi` is hundredths and the reserve is a whole number by construction (`maxCenti` = reserve x 100). `tenths = centi / 10` (integer division, so it floors), whole part `tenths / 10`, decimal digit `tenths % 10`. Text = whole part, plus «.» and the digit only when the digit is not 0, then «/» and `maxCenti / 100`. Examples: 1460 of 6700 -> «14.6/67»; 1498 -> «14.9/67»; 1500 -> «15/67»; 5 -> «0/67» (no minimum-1 rule in this view); full -> «67/67». The separator is always a dot, never the locale's (build the string from integers, no `String.format` or `NumberFormat`). Never rounds up, so the flask never shows more than the player has.
- **Percent view.** Value floored; never «0%» while Эфир is above zero (show 1%), never «100%» unless full (99% until full).
- The item tooltip line «Эфир: N из M» and the figures in the refusal text (the action-bar line was removed in 0.2.5) use the units rule for N and M: «Эфир: 14.6 из 67», «Эфир: 15 из 67». One pure function in `HudNumbers` builds both strings; `ClientMana.line` (the tooltip, `veldar.mana.line`) and `PowerDispatcher` (the refusals `veldar.msg.no_mana`, `veldar.msg.no_mana_short`) take it instead of whole units, so the flask and the line cannot disagree.

**Palette.**

| Part | Colour |
|---|---|
| Outline | `1A120B` |
| Inner rim | `A88C6A` |
| Empty | `3A2A20` |
| Fill, top of the glass | `6FD3F7` (light blue) |
| Fill, bottom of the glass | `2F78E8` (blue) |
| Surface glint | `E3F7FF` |
| Gold spark (Второе дыхание) | `FFD27A` |
| Notch line | dark `2B1B10` over cream `FFF1D6` (one of them always shows) |
| Refusal red | `FF5A44` (kept light enough to read on the empty colour) |

The fill is a vertical gradient fixed to the glass: row colour = linear mix of the top and bottom colours by the row's place in the interior (the middle is `4FA6F0`), so a pixel keeps its colour while the level moves and the level shows as a slice of the gradient. The surface row is that row's colour mixed 40% toward the surface glint. Amount rides on brightness, not on hue.

Readability (WCAG contrast ratios computed from these values, not seen in game): the bottom colour against the empty colour 3.3:1, the top colour 8.1:1; against the dark outline 4.4:1 and 10.9:1; against the inner rim 1.3:1 and 1.9:1 (a weak luminance step, held by the hue: blue against tan); the notch line always has one visible half (dark `2B1B10` is 3.9:1 on the bottom colour and 9.7:1 on the top one, cream `FFF1D6` is 3.8:1 on the bottom one). On snow and sand the dark outline carries the edge (11.5:1 and more); at night and in the Nether the blue and the rim do. The honey column of the Амулет накопления and the gold spark are orange and gold, so they stay apart from the blue.

**Behaviour.**
- **Cost preview:** while a power key is pressed on cooldown or refused, on a Shift+Z quote (the Амулет возобновления, 0.7; not built yet), and during a channel: a cream 50% slice from the level down to level minus price, for 30 ticks; the text shows «-14». If the level is below the price the slice reaches into the empty zone outlined red, so the shortfall is visible. Prices come from the synced power data (0.2.1).
- **Drip tick:** per coalesced drip (at most 1 per second) the surface row flashes glint for 3 ticks and one bubble pixel rises 2 px.
- **Refusal flash:** red outline plus a 25% red wash on the empty part for 6 ticks, plus the price slice. No shake.
- **Cold (from 0.3):**
  - Озноб (below 30%): frost speckle `CDE8F7` on the upper-left rim, the 30% line turns pale;
  - Стынь (below 10%): the glass tint toggles ice-white every 10 ticks (1 Hz, under the 3 Hz flash limit);
  - Пустота (below 1 unit): dark lid `CC140D08` over the interior, alpha breathing 70-90% over 60 ticks, text grey;
  - edge shadows (`ChillOverlay`) are separate and keep their own settings.
- **Full and empty:** at full the gauge fades to 35% after 200 ticks and returns at once on any change; empty never fades.
- **Второе дыхание:** a gold spark `FFD27A` at the tip of the drop (not the right rim, which belongs to the Амулет накопления); it stays gold on the blue fill: its blink dims the gold and never mixes it with the fill colour.
- **Амулет накопления (0.7):** a 1 px honey column `E0A040` just inside the right outline, bottom-up by charge / 20 through the area table; it blinks when the amulet pays.
- **Очаг:** the surface row pulses ±8% brightness over 40 ticks.
- **Вьюн:** while the road burns, the part of the fill that goes in the next 10 s shimmers. **Пожиратель sip:** white flash of the lost part. Both rules are unchanged.
- **Горнило:** the gauge drops once at the commit, not during the stream ([GORNILO_UPGRADE.md](GORNILO_UPGRADE.md)).
- **Visibility:** shown while the player has a master item (`hud.display` default `master_item`, or `always`); hidden by F1, in spectator and in creative; drawn after the hotbar, so effects, subtitles and chat cover it.
- **Overlaps accepted:** subtitles never touch the default corner (gauge top H-28, lowest subtitle box bottom H-30), except at W 320, where the default number sits above the drop (top H-37) and the lowest subtitle can cover it; the open chat bar covers H-14..H-2 (the text sits above it); the singleplayer autosave text covers the lowest rows for about 3 s.

**Config** (client, no screen, no drag editor).
- File keys:
  - `hud.corner`: BOTTOM_RIGHT (default), TOP_RIGHT, BOTTOM_LEFT, TOP_LEFT;
  - `hud.offset_x`, `hud.offset_y` in GUI px;
  - `hud.text`: units (default) | percent | off (the Russian words `числа`, `проценты`, `нет` are taken for them);
  - `hud.display`: master_item | always;
  - `hud.reduce_motion` (no blink, no pulse);
  - `hud.scale`: auto | 1 | 2 (auto gives 2x when GUI scale is 1 and the window is at least 720 high).
- Command `/veldar hud <key> <value>`, not a Fabric client command: the server tree has the node (`HudCommand`: completion, help), and `HudSettingsCommand` answers the line in the player's own chat on `ClientSendMessageEvents.ALLOW_COMMAND` and cancels the sending.
- TOP_RIGHT: y = 3 + (beneficial effect row ? 25 : 0) + (harmful row ? 26 : 0), eased over 6 ticks; toasts may cover it briefly.

**Implementation.**
- `HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, Veldar.id("mana_gauge"), ManaHud::extract)`, like `ArmorCooldownHud`. It inherits F1 hiding and the spectator skip. `addLast` ignores F1: do not use.
- Drawing:
  - `fill` for lines; `blitSprite(RenderPipelines.GUI_TEXTURED, id, x, y, w, h)` and its partial and alpha overloads;
  - `enableScissor/disableScissor` to clip the fill at the level row; `pose().scale` for 2x;
  - colours need alpha (`0xFFRRGGBB`); `text(...)` with shadow false.
  - Signatures exist in the 26.3 jar; behaviour not run in game.
- State from the existing `ManaPayload`; reset on `ClientPlayConnectionEvents.DISCONNECT`; animate on client ticks, interpolate the level with `getGameTimeDeltaPartialTick(true)`.
- Layout is pure: `ManaHudLayout.layout(W, H, config, scale, leftHanded, effectsOffset)`, footprint `ManaHudLayout.rect(W, H, config)`; `ArmorCooldownHud.layout` and `SignRow` take the blocked rects from `ManaHud.footprint(W, H)`.
- Item tooltip: `ArtifactTooltip`, costs in descriptions: `MasterDescArgs`; the Эфир figures in it go through the units rule above.

### Drops (passives pay by the drop)

Rules for the player: [MANA_CORE.md](../MANA_CORE.md), «Что платит эфир», «Пассивки».

- **Call.** `ManaService.drip(player, power, trigger)` returns paid or вполсилы (the caller applies the weaker mode). The price is the share of the reserve `R` in hundredths: `price = share x R x 100`, fractional values are fine because Эфир is stored as `centi`. Road: `per_second_share x R x (bonus - 0.10) / scale` per second, settled once a second in the existing pass; zero at or below +10%.
- **Line.** `L = max(drip.line_share x R, remainder rule)`, where `R` is the reserve and the remainder rule is the price of the cheapest ready event power of the loadout or one reaction. A drop is paid only if Эфир after paying stays at or above `L`; otherwise the passive is вполсилы and pays nothing.
- **State.** Per player per power a flag `full/weak` with hysteresis: it goes weak at the first refused drop and returns to full when Эфир reaches `L + drip.wake_share x R`. Kept in memory, recomputed on login.
- **Never refused, never a cooldown, never cold.** A drop cannot put the flask below the line, so it cannot cause cold or call a Мара. `drip` is never called from a death-save node (Набат edge, Порука rescue, Вернуть), a warning or a hook that another power triggers. Creative and spectator pay nothing.
- **Refund.** `ManaService.refundDrop(player, centi, power)` gives back a drop whose act did not happen after it was taken (in `BlockBreaker` a claim's `BEFORE` listener refused the block a vein drop was taken for, or every block of a paid 3x3 swing): the Ether returns, never above the reserve, `ManaStats` forgets it, the client hears with the coalesced drops; the weak/full flag stays as the drop set it. Callers today: `VeinHeart`, `WideDig`.
- **Own acts only.** Triggers are the owner's own hit, arrow, landing, step, swing or vein; the only exception is the chest rider (`iron_heart.heavy_hit`, a mob's hit taken, lock 30 ticks). A hit by a player never triggers or softens anything. Helpers do not touch drops: Амулет накопления, Подпитка, Огрех and Амулет возобновления skip the `drip` class; a crystal copy of a passive pays the same share.
- **Tell.** A drop is silent for Ищейка (it never posts to the noise bus). The tell: a spark in the master's dust colour, the master's sound at low volume (8 blocks), a tick on the flask. The first drop into вполсилы per power per real hour prints one action-bar line («Сухота: ниже черты, вполсилы»). No vanilla effects or icons.
- **Packets.** Drops are coalesced: at most one `ManaPayload` per second from drops, in addition to the existing rules.
- **Accounting.** `/veldar mana stats` shows spend per power and time вполсилы per master. Target after 0.2: under 10% of active time вполсилы for every master.
- **Cost-class table in the Russian doc** is А event, Б work, Р reaction, Д road, П passive (by the drop), 0 free; `mana_class` `drip` is П, a power with `mana` = 0 and no `drip` is class 0.

### Tests

**`ManaGameTest`** checks: reserve (birth value 10, each increment, cap 100, items only one's own and on the player, best of a master's items, access does not raise it, armor change trims Эфир); rate (formula, Второе дыхание from 60 and not above 90% of the flask, Очаг x3 within 24 blocks and not at 25, not in another world, not during combat hours, places do not multiply); sensitivity (k at reserve 10, 24, 38, 49, 97, zones at 30%, 10% and 1 unit, effect list empty, 60 seconds without penalties, reactions not below 10%, «Вернуть» lower); Ether rites (fixed order, each once per player; a rite out of order does nothing; moving more than 3 blocks or damage during the hold breaks it and spends nothing; the structure check for each of the four; a built structure serves a second player once; the offering is spent only on completion; no Ether refill) and other sources (camp once, Частица эфира no more than 3 per day, Поминки not for a death from a player and not at one's own obelisk, once per obelisk and once per real day per person, at a Fresh, Open, Rooted and Memorial obelisk alike); obelisk drain (the share by power only: a FRESH, OPEN or ROOTED obelisk at power 100-67 the first band, lower bands at 66-34 and 33-1, nothing at power 0 (MEMORIAL); of `R` per second within the radius, owner too, several obelisks do not stack, floor at 0, not in creative or spectator, not inside the Свеча circle, not with the shovel in the main hand, not within 3 blocks of a burning Поминки candle, one message on entering, no noise-bus post); cost (spend only on success, message priority, double Z, a channel refunds on interruption, remainder rule); saving and packets (codec, logout and login without offline growth, `copyOnDeath`, death = 50% of the reserve, world change, the End; sleep: a real bed gives full Эфир, a straw one and an early wake-up give nothing, the order of `isSleepingLongEnough()` and `EntitySleepEvents.STOP_SLEEPING` is to be checked; zero packets with a full flask over 10 s).

**Drops** (in `ManaGameTest` or a separate `DripGameTest`): Эфир never goes below the line from drops; the remainder rule raises the line; wake at line + 10% of the reserve (and no flicker around the line); no drop in creative or spectator; no drop from a player hit; Амулет накопления does not pay a drop; a drop never refuses a death save or a warning; coalescing (at most one packet per second); `/veldar mana stats` counts spend and time вполсилы.

**Recall price:** the tests are listed in the «Recall price» row above; the recall itself (every place it pulls from, every check, both crash orders) is tested as in [MASTER_POWERS.md](MASTER_POWERS.md), «Recall (Призыв)».

**Mutations for the verifier:** a drop below the line; missing hysteresis (flicker); a drop charged on a PvP trigger; a drop that refuses a death save; penalties without k; tier sum instead of the maximum; no channel refund; spend on refusal; offline growth; forgotten remainder rule; lost `copyOnDeath`; rite applied twice; Ether rite accepted out of order; obelisk drain stacked for two obelisks; obelisk drain in the Свеча circle; obelisk drain that picks the share by state instead of power, ignores power or drains from a MEMORIAL; a recall charged on a refusal; a recall counted in the remainder rule or the drip line; a recall cooldown kept in `CooldownService` (a relog resets it); a percent text that shows «0%» above zero; a units text that rounds up (14.98 as «15/67») or keeps a «.0» («15.0/67») or uses a comma; the action-bar line in another format than the flask; a cost preview that is not clamped to the level.

**Client-side:**
- Unit tests: the area tables are monotonic; `ManaHudLayout.rect(W, H, config)` never intersects the vanilla rects or the sign row for any corner; the percent rule (floor, «1%» above zero, «99%» until full); the units rule (1460 of 6700 -> «14.6/67», 1498 -> «14.9/67», 1500 -> «15/67», 5 -> «0/67», full -> «67/67», a dot under every default locale, the reserve never has a decimal part); the widest units string fits 44 px; config keys parse and bad values fall back to defaults.
- `ChillClientGameTest` checks the exact vanilla texture, increasing alpha, visual teaching at low reserve, the six-sign cap and flask drawing. `runClientGameTest` is green and creates nine non-empty PNG files with numeric prefixes: warm, chill, frost, void, day, night, bed-warm, cold + 6 signs + flask, and separate vanilla powder snow. Their presence is automatic evidence only: HTTP 400 prevented manual viewing, so visual readability remains unverified.

**0.3.5 integration result:** `./gradlew clean build` is green with 1026 server JUnit tests. Codec, relog and transient persistence rules are covered automatically. A real full 0.3.4 world copy and a physical restart were not exercised; neither was a live game with friends.

**Live game only** (`CHECKLIST`): sleep until morning and refill, Очаг x3 by eye, readability of the flask and shadows, whether the cold is annoying, the «скупо» feel for the archer, whether Скок is too cheap.

### Size and versions

The core (attachment, rules, dispatcher, commands, a client view object, tests) is size M, sensitivity S-M, reserve rites M; all together about 1.5-2 steps. The core with the client view and the action-bar line, Очаг, the obelisk drain (0.15 in step 0.2.7) and accounting are in 0.2; the drop gauge is not drawn in 0.2.2: it costs +0.25 (S) in step 0.2.5, together with the sign row (number text, cost preview, `/veldar hud`); the blue fill and the «14.6/67» number as the default view ship in step 0.2.14 (+0.15). The first Ether rite (structure check +0.3) is also in step 0.2.5. Cold looks stay in step 0.3.5, the Амулет накопления column in 0.7. Cold, Второе дыхание, camps and anchor are in 0.3; rites 2 and 3 in 0.4.7 (+0.6); rite 4 in 0.6.11 (0.4); power costs are wired to the core as the powers ship (0.2, 0.3, 0.6); the recall price (a JSON block, one spend call and the attachment) ships inside step 0.3.15 with the recall itself. The drop class adds size M 0.6 to step 0.2.2 (0.2.2 stays 1.6 steps: the Ether core and the drop class feed a client view object and the action-bar line, no drawing); the hook of each passive is counted in the step of its power. Steps: [ROADMAP.md](../ROADMAP.md).
