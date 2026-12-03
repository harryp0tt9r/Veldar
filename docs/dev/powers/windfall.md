# Development notes: Windfall (Бурелом), axe

Implementation notes for Claude and developers, split from [powers/windfall.md](../../powers/windfall.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to build

**Подруб** (step 0.2.11 together with Сухота, step weight 1.25; size M, no signs)
- Event `PlayerBlockBreakEvents.AFTER` with the toggle on and `!isShiftKeyDown()`. The toggle is on H: check that the shared node `Toggles` accepts the H key (the H key is introduced in 0.2).
- The tree checks are the same as in the Skript version: a natural log, a crown of at least 8 leaves, a height of at least 4, natural ground, at most 2 foreign blocks nearby.
- The trunk is laid out as blocks (log axis along the line) on the first free cell above the ground along the line; if there is no room, the log drops as an item. The logs land one at a time, every 2 ticks, ordinary ones, matching the number of logs in the trunk.
- Damage along the line (6): shared node `CanAffect`. If a non-enemy stands in the way, the power refuses with no cooldown and no Эфир spent.
- Speed-up: transient modifier `veldar:windfall_chop` on the `BLOCK_BREAK_SPEED` attribute (+50%); the attribute exists, verified from the bytecode; this is not a potion effect. Applied while the player's gaze is on the logs of this trunk (checked once every 2 ticks), removed after 10 ticks.
- Add-on (L, not in the plan): `FallingBlockEntity.fall(...)` with horizontal velocity.

**Дымокур** (step 0.3.13 together with Поводырь, step weight 1.45; size M, 1 sign «В дыму»)
- Key X. The smoke lives in trail memory: server memory only, particles every 10 ticks, limit of 64 marks per player and 256 per server, density drops when more than 6 players are nearby.
- Targets: `getEntitiesOfClass` once every 10 ticks, `setTarget(null)`.
- Curing: `ZombieVillager.startConverting(UUID, int)` is private, an accessor or a classtweaker is needed (`setVillagerConversionTime` is public, verified).
- The only place with a vanilla effect: `startConverting` itself removes Weakness from the zombie villager and applies Strength (verified from the bytecode). This is a vanilla effect on a mob, without an icon, and our code does not apply it; the autotest keeps a whitelist of this one pair. Another such place, if it turns up, will be hidden (no icon and no particles) and entered as a second exception.
- Game test: repeated cures do not stack discounts beyond the vanilla gossip cap.

**Был человек** (step 0.6.5 «Милость и Вернуть», size M, 1 sign «Души»)
- `AFTER_KILLED` with a check of the axe instance and the tag `#veldar:risen`; `RuntimeState` (souls per player); a pass once every 10 ticks over `PlayerLookup.around`; `LivingEntity.heal`; `sendParticles`; the apple counter (real-time days); the mob's `tickCount < 100` at death (the filter "younger than 5 s"). Risen with the mark «обряд» (raised at the Горнило) give no souls and no drops.
- «Вернуть» is the second consumer of the shared death-rescue node (`ALLOW_DEATH`; order: Порука, then «Вернуть»; one rescue per death). The node is built in step 0.2.6 together with Набат.
- Велдар is an ordinary zombie by type, but a boss by tag: `CanAffect` and the risen condition look at the tag, not at the type. Test: no apple drops from Велдар.
- Sensitivity test: Милость does not lower Эфир below 10%, «Вернуть» does.

### Settings

Common switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Бурелом keys:

| Key or flag | What it configures |
|---|---|
| `windfall.chop_speed` | speed-up of trunk breaking (+50%); 0 restores the normal speed |
| `grant.cooldown` | lock of Дымокур (the same key as for Подколодная) |
| `#veldar:risen`, `#veldar:bosses` | tags of the risen and of bosses |

The other numbers of the card are in the power's data; the key names are not defined yet.
