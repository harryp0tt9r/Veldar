# Development notes: Master powers overview

Implementation notes for Claude and developers, split from [MASTER_POWERS.md](../MASTER_POWERS.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

- **Checked against bytecode and API 26.3.** Natural spawning is impossible closer than 24 blocks to any player (`NaturalSpawner.isRightDistanceToPlayerAndSpawnPoint`, 576 = 24 squared), so the Караул has no light. Vanilla `ZombieVillager.startConverting` itself removes Weakness and applies Strength: the autotest keeps a whitelist of exactly this one pair and after each power checks that the effect lists of the player and the target are unchanged. `ItemEntity.age` is private, `setExtendedLifetime()` sets -6000.
- **«Враг»** checks the shared `CanAffect` node: a mob of type `Enemy`, not from the tag `#veldar:bosses` (vanilla has no boss tag). «Вставшие» is the tag `#veldar:risen`.
- **H key.** The dispatcher goes "hand first, then armor": with a master weapon in hand, H does not reach the armor (Порука, Перекладные), a test is needed. `MAX_Z = 2` is the number of Z powers per press, not related to stages.
- **Risky hooks, by cost of a mistake:** `ALLOW_DEATH` and damage types `veldar:debt`, `veldar:oath`; the obelisk module `veldar-graves` (a fork of third-party code that holds a dead player's whole inventory in a block entity); `hurtServer` (Сухота, mace, Радуница); launching a player by velocity; Калитка (visibility and piglin memory); private signatures that float between 26.x; own blocks with ticks; search through loaded chunks and traversal of projectiles; synchronization of signs and Эфир.
- **Drops.** The cost class for passives ("by the drop", `ManaService.drip`) is described in [MANA_CORE.md](MANA_CORE.md), «Drops».

## Death graves (veldar-graves, the obelisk)

The one place for the obelisk layer; the cards (`powers/earth_rumble.md`, `powers/night_hag.md`) link here. Rules for the player: [MASTER_POWERS.md](../MASTER_POWERS.md), «Обелиск смертника (после каждой смерти)». The death container is the «обелиск смертника», a real block of our mod made by the module `veldar-graves`; the whole inventory, master items included, lies inside it. The домовина is a particle mark with its own saved data, not a block.

### Module, licence and shipping

- **Fork.** Universal Graves (Patbox) 3.13.0+26.3, Fabric, published 2026-09-10, LGPL-3.0-only, copied into our repo as the separate Gradle module `veldar-graves` (own mod id, own jar). Version pinned to 26.3. On a Minecraft update we port the module ourselves; world backup before every update.
- **Keep:** death capture of all slots (other mods' slots through its inventory-mask API), XP by the vanilla rule, safe-spot search, protection (owner only for 30 minutes, the killer of a player at once), restore to slots, the death compass, admin open (creative plus permission).
- **Strip:** Polymer and the text-display visuals: no `eu.pb4:polymer-*` dependency, no virtual block, no packed icons. Every player has our client mod, so the visual is a real block with a block entity renderer.
- **Add:** the obelisk (block, renderer), the drain, the 30-minute crumble and drop, master items inside with no veto, the hooks listed below.
- **Shipping.** The main mod includes the module as a nested jar (Fabric jar-in-jar, `include(project(":veldar-graves"))`). The nested jar carries `LICENSE` (the LGPL-3.0 text), Patbox's copyright notice and `CHANGES.md` (a list of our changes). The server kit holds `veldar-graves-<version>-sources.jar` next to it, so anyone can read, change and swap the module.
- **Why a separate module.** The LGPL lets a program under other terms use an LGPL library when the library stays a separate, replaceable piece with its own licence, notice and source. Then our code keeps our terms (All-Rights-Reserved). Pasting their files straight into our own sources would make them part of our work, and the whole mod would fall under the LGPL. So no copied file lives outside `veldar-graves/`, and the main mod reaches it only through its API and events. Our edits inside the module stay LGPL and ship in its sources jar.
- **Size.** Step 0.2.7, 1.7 steps: fork and strip Polymer 0.5; obelisk block and renderer 0.2; drain 0.15; 30-minute crumble and drop 0.05; death record and tests 0.25; void death to last ground 0.15; Схорон 0.4.

### Obelisk block

- Two blocks high: the lower half carries the block entity, the upper half is a shell that forwards use. Placement uses the upstream safe-spot search for a 2-block column.
- The block entity stores owner, cause of death, killer-is-player flag, creation game time, XP and all stacks (slots of other mods through the masks). Owner name and cause are synced to clients.
- `BlockEntityRenderer` (client): the name and the cause carved on the faces, a faint emissive glow. A simple model and texture of our own; the stone obelisk is the only visual.
- Opening: the owner's ПКМ returns every stack to its slot (masked slots too), overflow drops at his feet, XP is paid out, the empty obelisk is removed without a drop. A PvP killer may open at once; others are refused for the first 30 minutes. Master stacks that overflow take the protected drop path.
- Protection: `ServerLevel.mayInteract` plus an explicit skip: копание 3x3, Подруб and Засыпь never break an obelisk.

### Drain tick

- Once per 20 ticks over the in-memory registry of standing obelisks (filled on chunk load): collect the set of players within 6 blocks of any obelisk (a set, so several obelisks do not stack); the owner is not excluded. Skip creative and spectator; skip a player inside a live Свеча circle (the shared circle registry of [powers/night_hag.md](powers/night_hag.md)); skip the Гул Земли owner whose main-hand stack is his master shovel («могильщик»; the off hand does not count); skip everyone within 3 blocks of an obelisk while a Поминки rite runs at it. For everyone else subtract 2% of the reserve (the maximum) from the current Эфир, floor 0.
- It is not a spend: no `ManaService.cost`, no tier, no «вполсилы», no lock, and no Ether noise, so Ищейка and the other чуткие do not hear it. Cold thresholds read the lowered Эфир as usual; in 0.2 there is no cold yet.
- The line «Обелиск тянет эфир.» is sent when a player enters the radius (not while he stays).

### Crumble and drop

- Expiry is absolute: creation game time + 36000 ticks. Downtime does not count (no real-time mode); Схорон never resets it. The block entity ticks while its chunk is loaded; a chunk loaded late crumbles on its first tick.
- At expiry the obelisk is removed with a crumble effect and everything falls out at its spot: ordinary stacks as item entities with the vanilla 5-minute despawn, XP as orbs, stacks with `Protection.isProtected(stack)` (masters, twins, blanks, Hearth item) through the existing protected drop path (never despawn, invulnerable, fire and lava proof, void rescue).

### Hooks (events and calls of the module)

- `CHOOSE_SPOT(owner, deathPos, killerIsPlayer)`: Домовина answers with its position; the module searches a safe spot around it. The obelisk is raised in the домовина at once.
- `CREATED`, `MOVED(from, to)`, `REMOVED(reason: opened, crumbled, broken)`: Свеча starts, follows and ends its thread; Поминки breaks a rite when the obelisk goes. No polling.
- `ObeliskMover.move(obelisk, target)`: used by Схорон only. It ticket-loads the target chunk, places the block pair with the same record (creation time unchanged, so the timer goes on), removes the old one. On failure nothing moves and the player reads one line.
- Queries: obelisks near a position, the obelisk at a position, the record (owner, killer flag, creation time).

### Glue (package `dev.veldar.grave`, in the main mod)

- **Void:** in our `ALLOW_DEATH` node (0.2.6), for damage type `out_of_world` the dying player is moved to his last ground position in the same dimension (stored every 20 ticks while on ground) before the death is processed, so the obelisk stands on ground. VoidRescue stays as the second net for master stacks that fall out.
- **Respawn point (Схорон):** read from the live owner, or from his saved player data when offline; a bed or respawn anchor in any dimension, whose block must still exist (verify against 26.3). No point: refusal with «У Вани нет кровати: Схорону некуда нести.», nothing spent, no cooldown.
- **Amulet slot (0.7):** the module's inventory mask if the slot lives outside `Inventory`.

### Config preset (server kit)

The fork keeps the upstream config format; kept keys keep their names, new keys are ours and are fixed when the fork is cut.
- `obelisk.crumble_ticks` 36000: owner-only time and crumble in one timer (the upstream protection and self-destruction timers collapse into it). `obelisk.drain_radius` 6, `obelisk.drain_share` 0.02, `obelisk.drain_period` 20.
- `protection.use_real_time` false; `protection.attackers_bypass_protection` true (the killer of a player may open at once).
- `storage.experience_type` vanilla: min(level x 7, 100) goes in (the LORE rule).
- `placement.restore_replaced_block_after_player_breaking` false: lava does not come back.
- `player_grave_limit` -1, `give_death_compass` true; GUI teleport to the obelisk and remote fetch/break disabled (a free teleport that would bypass Схорон).

### Risks

- **A bug that eats a friend's gear** is worse than any other: the module holds a whole inventory in a block entity. Mitigation: the tests below, version pinned to 26.3, world backup before every Minecraft update.
- **Updates:** on a new Minecraft version the module is ported by us; the cost sits outside the plan.
- **Licence hygiene:** see "Why a separate module"; the build test below guards the nested jar, `LICENSE`, the notice and the sources jar.

### Tests

The module is on the game-test classpath.
- Death in lava, in the void, in the End, by a player, with a master item, with a full inventory; two deaths in one tick; `keepInventory` on gives no obelisk.
- `veldar:artifact` survives death and opening; Reconciler does not flag a master that lies inside an obelisk.
- Drain: the owner and a friend at 6 blocks lose 2% of the reserve per second down to 0, nobody at 7; two obelisks do not stack; creative and spectator, a player inside a Свеча circle, and the shovel in the main hand (not the off hand) are not drained; the line is printed once on entering.
- Crumble at 36000 ticks: stacks on the ground, an ordinary one despawns after 5 minutes, a master survives fire, lava, void and 10 minutes; a late chunk load crumbles on its first tick; the owner's ПКМ before that restores the slots, overflow at his feet, the empty obelisk is removed.
- A standing obelisk survives 3x3, Подруб, Засыпь.
- Схорон and Домовина: the move keeps contents and creation time; move into an unloaded chunk; no respawn point is a refusal; `CHOOSE_SPOT` raises the obelisk in the домовина.
- Build: the mod jar contains the nested module jar with `LICENSE` and the notice; the sources jar is in the kit.
