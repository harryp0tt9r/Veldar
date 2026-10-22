# Development notes: Sensitive mobs

Implementation notes for Claude and developers, split from [MANA_MOBS.md](../MANA_MOBS.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### Cost and order by version

The unit is a session; the adjusted figure («с поправкой») is 1,5-2 times larger, based on the experience of 0.1.8-0.1.13. Versions and steps: [ROADMAP.md](../ROADMAP.md). Size per the document (adjusted figure in parentheses, in steps): mark framework M 0,6 (0,9-1,2); Пожиратель S 0,3 (0,45-0,6); Частица эфира S 0,2 (0,3-0,4); Ищейка M 0,5 (0,75-1,0); Звонарь M-L 0,7 (1,0-1,4); eyes layer and 5 textures M 0,5 + art (0,75-1,0); materials S-M 0,4 + art (0,6-0,8); Мара M 0,6 (0,9-1,2); Беглец L 1,1 (1,65-2,2); Велдар L 1,3 (1,95-2,6). Total 6,2 (9,3-12,4).

- **Minimum:** framework, Пожиратель, Частица эфира, Ищейка, materials (about 2,0 per the document, 3,0-4,0 adjusted); the links are independent, except Мара (Оберег from 0.7).
- **Steps of 0.5:** framework and items (0.5.4), Пожиратель and Частица эфира (0.5.5), Ищейка (0.5.6), Звонарь (0.5.7), eyes layer (0.5.8, cut first), Мара (0.5.9), materials in tags (0.5.10). Вставшие у Горнила - 0.6.10, Оберег - 0.7, Заложный - 0.9. The price and recovery hooks for Беглец exist from 0.2.2; Велдар ships together with the «Вставший мастер» ([CONCEPT_GORNILO.md](../CONCEPT_GORNILO.md)).
- **Fallback items.** Until a link is ready, the tier tag holds a vanilla item: tier I - rotten flesh (6 pieces), II - spider eye, III - ghast tear, so that the small Горнило (0.3) and the refinements (0.4) work before the creatures exist. The lines are removed in step 0.5.10 (one line in JSON, a test on the tag), otherwise rotten flesh will devalue hunting.

### What is needed from other parts

- Эфир: current value and reserve; add and remove with the source «моб»; a price multiplier hook and a recovery pause hook (Беглец); an event «сила применена» with a sound radius (Ищейка); reading the cold zone and the «Ложе греет» flag (Мара). Reserve growth: Частица эфира through the same mechanism as the other items; counters of eaten items on the player (`veldar:mana_growth`).
- Очаг: `HearthService.status` («рядом с зажжённым Очагом в радиусе R»). Оберег: «точка под Оберегом».
- `CanAffect` and «Был человек» take the mark into account, not only the type: Велдар is a zombie by type but a boss (the tags `#veldar:bosses` and `#veldar:risen` work by type).
- Горнило: tags `veldar:ritual_memory/tier1-3` (read from the «Память» pedestal), risen mobs with the mark «обряд» (table `veldar:altar_risen`; instability of the big Горнило may raise one extra, at most 2 extra at stage 3). Изборник: the entry «Чуткие» (`ResearchStateManager.grantFact`).

### How it works (verified against the 26.3 bytecode and the fabric reference)

- **Mark** `veldar:sensitive` is a Fabric attachment on a vanilla mob: link, day of conversion, number of sips, what was stolen and from whom, origin flag. `persistent(codec)`, `copyOnDeath()` (zombie -> drowned), `syncWith(streamCodec, AttachmentSyncPredicate.all())` (to clients with the mod, for the eyes layer).
- **Conversion** in `ServerEntityEvents.ENTITY_LOAD`: `entity.isLoadedFromDisk()` is false and `entity.spawnReason()` equals `NATURAL` (other `EntitySpawnReason` values do not get the mark). The handler is idempotent; modifiers by id `veldar:sensitive/<звено>` (`addOrReplacePermanentModifier`) on `MAX_HEALTH`, `ATTACK_DAMAGE`, `MOVEMENT_SPEED`, `FOLLOW_RANGE`, `KNOCKBACK_RESISTANCE`, `SCALE`, `ARMOR`, `SPAWN_REINFORCEMENTS_CHANCE`.
- **Sip:** `ServerLivingEntityEvents.AFTER_DAMAGE` (the victim is a `ServerPlayer`, the source is a marked mob, `damageTaken > 0`, not `blocked`). Return and loot in `AFTER_DEATH`, drops through `LootTableEvents.MODIFY_DROPS` or by creating the item directly.
- **Despawn:** `checkDespawn()` looks only at `isPersistenceRequired()` and `requiresCustomPersistence()`; the name has no effect. Player activity: `ServerPlayer.getLastActionTime()`.
- **Звонарь:** a mixin on `Creeper.explodeCreeper()` (private; `ServerExplosionMixin` already exists nearby), the cloud is a list in server memory. Minimum without a mixin: radius via a class tweaker, blocks break as in vanilla.
- **Ищейка:** a call on the noise bus in the power dispatcher (`PowerDispatcher`) after a successful use. Drops of the passives (`ManaService.drip`), the passive powers themselves and the drain of a death obelisk never post to the noise bus; only the Набат bell does. **Мара:** a director running once every 40 ticks, `EntityType.spawn(ServerLevel, BlockPos, EntitySpawnReason)`, `Vex.setLimitedLife(900)`. **Беглец:** `Enderman.teleport(x, y, z)`, a mixin on the follow target has not been tried. **Велдар:** `ServerBossEvent`, `setGlowingTag(true)`.
- **Particles and eyes:** `ServerLevel.sendParticles`, one particle every 10-20 ticks. Layer: `EyesLayer` (abstract, `renderType()`), `LivingEntityRenderLayerRegistrationCallback.EVENT` and `RegistrationHelper.register(RenderLayer)`; the mark goes into the render state through `RenderStateDataKey` and `FabricRenderState`.

**Not checked against 26.3, to verify at the start of the work:** populating `RenderStateDataKey` from the mark (first); showing the full name (Пожиратель, Ищейка, Звонарь, Мара, not a short form) over the head when looked at; `MODIFY_DROPS` for mob loot; the `explode` signature for an explosion without block destruction, and the exact damage; moon phase `день % 8` (`getMoonPhase` not found in `Level`); what the vex does when its time runs out (`starve` is expected); whether the Parched skeleton fires tipped arrows; spawn shares of 20% each; how the Горнило creates mobs with the «обряд» flag and zeroes their experience; reading the tier tag from the «Память» pedestal.

### Tests

Server game tests; players come from `makeMockServerPlayerInLevel()` (a FakePlayer takes no damage and does not tick).
- **Conversion:** of 400 zombies with the reason `NATURAL` near an active player (rank 1, day 5), 15-25% get the mark; other reasons, an inactive player (60 seconds), excluded bases (Husk, Stray, Bogged, Parched, cave spider, charged creeper), the Nether, the End - 0.
- **Gates:** reserve 29 and 30 (Ищейка), 59 and 60 (Мара), 89 and 90 (Беглец, Велдар); day 1, Ищейка before day 8, Беглец before day 50 - 0.
- **Очаг and limits:** within 48 blocks 0; at 48-150 about 0,6; within 24 blocks the mark is removed in 3 seconds; the mark survives a chunk reload and conversion into a drowned; the fifth Пожиратель at rank 2 and the 33rd per world get no mark; after 16 killed in the square the chance drops to a quarter.
- **Пожиратель:** эфир 80% - sip, 40% - no sip, a sip does not lower it below 50%; shield, Заслон, Отвод, armor - no sip; at most 3 sips; return (player logged out - no error); skeleton: on a hit, not on a miss.
- **Ищейка:** X within 24 blocks yes, at 30 no; Набат at 48; Сполох the 3 nearest, no farther than 64; Калитка, sleeping, a passive drop and the obelisk drain no. **Звонарь:** killed before the explosion (and with a lit fuse) - a cloud for 5 seconds with caps of 30 seconds and 100% per day, blocks intact; one that exploded - a triple sip.
- **Мара:** conditions and refusals (Очаг 48, Оберег, sleeping, «Ложе греет», spectator, creative mode, peaceful difficulty, `doMobSpawning`); at most 2 alive and 6 per real day per player; leaves at эфир above 40% for 10 seconds and near a bed.
- **Беглец:** эфир 90% yes, 80% no; circle 8: x1,5, recovery stops; healing 1 per 5 units, at most 10 per minute; leaves within 24 blocks of the Очаг. **Велдар:** starts when a second player is nearby; repeats after 3 hours; 60 seconds without players - disperses; summoned mobs give no rewards; Подхват refuses; no apple.
- **Drops:** fall, lava, cactus, hopper, pet, lead - none. Частица эфира: the fourth within a day and the eleventh are not eaten. Вставшие у Горнила drop nothing. Tags `veldar:ritual_memory/tier1-3`: after the fallback line is removed, the fallback item does not fit.
- **Everywhere:** the player's list of vanilla effects is unchanged. **Client:** screenshots (eyes, vanilla client, flash on the flask, action bar no wider than 430 pixels); 32 marked mobs, a Spark measurement.
