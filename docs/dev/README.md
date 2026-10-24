# Development notes (docs/dev)

Language: English. Audience: Claude and the developer. The Russian documents one level up are what the user reads and decides on; they hold the rules, numbers and open questions. This folder holds how to build it: hooks and mixins, state and storage, tests, sizes, JSON keys, API checks.

Rule: one fact, one place. A number that is a game rule stays in the Russian document. Do not copy it here; link to it.

## Files

| File | Source document |
|---|---|
| [MASTER_POWERS.md](MASTER_POWERS.md) | [../MASTER_POWERS.md](../MASTER_POWERS.md): shared nodes, total size, death graves and blackening, recall (Призыв) |
| [MANA_CORE.md](MANA_CORE.md) | [../MANA_CORE.md](../MANA_CORE.md): mana core, HUD (drop gauge) geometry, tests, common JSON settings |
| [FINALE_CONCEPT.md](FINALE_CONCEPT.md) | [../FINALE_CONCEPT.md](../FINALE_CONCEPT.md): finale idea (own dimension, city, vanilla dialogs), candidate libraries and licenses; not planned |
| [MANA_ECONOMY.md](MANA_ECONOMY.md) | [../MANA_ECONOMY.md](../MANA_ECONOMY.md): Trinkets spike, licenses of reference mods |
| [MANA_MOBS.md](MANA_MOBS.md) | [../MANA_MOBS.md](../MANA_MOBS.md): mob hooks, farm protection tests |
| [CONCEPT_GORNILO.md](CONCEPT_GORNILO.md) | [../CONCEPT_GORNILO.md](../CONCEPT_GORNILO.md): crafting and altar implementation |
| [GORNILO_UPGRADE.md](GORNILO_UPGRADE.md) | [../GORNILO_UPGRADE.md](../GORNILO_UPGRADE.md): data, service, rite tests |
| `powers/<id>.md` | the master card [../powers/<id>.md](../powers/): hooks, state, tests and JSON keys per power |

Master ids: iron_heart, night_hag, storm_petrel, starfall, dry_wind, snake_tongue, great_serpent, windfall, earth_rumble, lodestar.
