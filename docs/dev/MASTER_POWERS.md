# Development notes: Master powers overview

Implementation notes for Claude and developers, split from [MASTER_POWERS.md](../MASTER_POWERS.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

- **Checked against bytecode and API 26.3.** Natural spawning is impossible closer than 24 blocks to any player (`NaturalSpawner.isRightDistanceToPlayerAndSpawnPoint`, 576 = 24 squared), so the Караул has no light. Vanilla `ZombieVillager.startConverting` itself removes Weakness and applies Strength: the autotest keeps a whitelist of exactly this one pair and after each power checks that the effect lists of the player and the target are unchanged. `ItemEntity.age` is private, `setExtendedLifetime()` sets -6000.
- **«Враг»** checks the shared `CanAffect` node: a mob of type `Enemy`, not from the tag `#veldar:bosses` (vanilla has no boss tag). «Вставшие» is the tag `#veldar:risen`.
- **H key.** The dispatcher goes "hand first, then armor": with a master weapon in hand, H does not reach the armor (Порука, Перекладные), a test is needed. `MAX_Z = 2` is the number of Z powers per press, not related to stages.
- **Risky hooks, by cost of a mistake:** `ALLOW_DEATH` and damage types `veldar:debt`, `veldar:oath`; item drops (Погост); `hurtServer` (Сухота, mace, Радуница); launching a player by velocity; Калитка (visibility and piglin memory); private signatures that float between 26.x; own blocks with ticks; search through loaded chunks and traversal of projectiles; synchronization of signs and Запал.

