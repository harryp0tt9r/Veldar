# Changes to Universal Graves 3.13.0+26.3 (Patbox, LGPL-3.0-only)

Fork: veldar-graves 3.13.0+veldar.1, made for the Veldar mod. Upstream commit
7f7508e019b1dd845b54ff56e0cd140e150ddd93 (tag 3.13.0+26.3). Dated 2026-10-26.

## What the module is now

A death obelisk: a real two-block-high block of the module (`veldar_graves:death_obelisk`) that stands where a player
died and holds everything he carried. Anyone opens it (a chest-like, take-only view); the owner's use puts everything
back into its slots; an emptied obelisk is removed. The record of the stacks lives in one SavedData
(`GraveManager`), the block entity holds only the record id and the fields the client shows.

## Obelisk and Return

- All appearances now use the full lower and upper cells for both targeting and collision. Veldar outlines the intact pair as one 1×2×1 box. Decorative pieces do not extend it.

- The main mod opts new death records into the corruption check. Records from older worlds without the engine flag load with the original expiry behavior.
- The Recall adapter checks the recorded slot and moves one existing stack. Its withdrawal witness is saved in `GraveManager` alongside the remaining inventory and the removed obelisk's tombstone.
- New graves choose one of six dark two-block models. The record stores its Appearance string and both block halves share the same selection.
- Existing palettes keep all eight earlier appearances. A missing Appearance field defaults to base. These eight IDs resolve to the six rebuilt Void models without rewriting chunks. The client draws monochrome seals and retains the retractable crown on base.

## Removed (stripped)

- All of Polymer (core, resource pack, virtual entities): model holders, text and item display models, `GraveTextures`,
  the XP entity, the icon item, the Polymer compass item and its component. The block is a real block now.
- sgui and the GUIs (`ui/*`, `IconData`): replaced by a vanilla chest screen over our own menu.
- The config system (`BaseGson`, `Config`, `ConfigManager`, annotations, legacy config, `Variant`, wrapped types),
  `GraveGameRules`: replaced by `GraveSettings` (same field paths for the settings that remain).
- Commands, the `/graves` tree, `GenericModInfo`, `CardboardWarning`, `GenericCost`, the protection provider, all
  compat classes (goml, inventorio, accessories, trinkets, save-gear-on-death), the data-fixer mixins and the access
  widener, the Create compat mixin, accessors used only by stripped code.
- The player-made gravestone (container grave, visual grave and their items, blocks and block entities), `TempBlock`.
- 22 of 24 lang files (`data/universal_graves/lang`), the sgui font and textures, logos, claim-mod tags, the gravestone
  loot table and recipe, the `blocked_enchantments` tag.
- Features: protection time and expiry, payment to unlock, teleport to the grave, moving graves, remote fetch, the owner
  window and the killer bypass, grave count limits, the grave list.
- Dependencies: everything but Minecraft, Fabric Loader and Fabric API.

## Changed

- Package kept (`eu.pb4.graves`), registry namespace is `veldar_graves` (upstream `universal_graves`), mod id
  `veldar-graves`.
- `GravesMod`: rewritten (upstream's startup, config, command, compat and Polymer wiring are gone): registers the block, the vanilla
  inventory mask, the manager's life with the server (rebuilt at start, cleared at stop), the per-tick pass, the use gestures and the
  delivery of the stacks that found no obelisk at a respawn; run 2 adds the chunk-load mark (`ServerChunkEvents.CHUNK_LOAD`) that
  makes the FRESH time of the records in a late chunk checked on its first tick.
- `LivingEntityMixin`: still injects before `dropEquipment` in `LivingEntity.dropAllDeathLoot`; the failure net now
  logs the stack list and relies on `GraveUtils.createGrave` having undone its record.
- `GraveUtils`: creation is atomic in one tick (find the spot, write the record with the stacks, set the block and its
  entity, then empty the player). No next-tick placement, no drop on a veto, a missing block entity or a lost position.
  The cursor stacks, the 2x2 grid and an open menu's inputs are captured too (the menu is closed after the first
  pass and the player is captured again; a death whose only stacks sit in the grid or a menu still makes an obelisk).
  The villager trade screen and the beacon screen drop their inputs for a dead player, so those stacks are moved onto
  the player before the close. XP in: min(level x 7, 100) through one replaceable function.
- Placement (`GravePlacement`, new, replaces upstream's position search): the ladder is air = first floor below, water =
  at the spot (waterlogged), lava = first free column above the surface (never beyond a roof), solid = nearest free 2-high column within 8
  (then 16), the player's last ground, then a forced placement. It clamps into the world border and the build height,
  never loads a chunk and never shifts at random.
- `Grave`: owner id and name instead of a game profile; death cause stored through `ComponentSerialization.CODEC`;
  state (FRESH, OPEN, ROOTED, MEMORIAL), power, engine flag and a killer-is-player flag in the record from day one;
  no protection, payment, allowed ids, teleport, move or placeholders; access is open to everyone; nothing drops when
  a record is removed (the admin removal is the one exception); a corrupt record is kept verbatim and logged.
- `GraveManager`: records keyed by id, owner and location; corrupt records and tombstones (for blocks of removed
  records in unloaded chunks) are persisted; a per-second pass puts back a missing block, ends the FRESH time and fires
  the tick event; a put-back that finds its column blocked moves the record and clears the half that still stands at
  the old column (never another record's); the instance is cleared when the server starts and stops.
- `GraveBlock`, `GraveBlockEntity`, `GravesRegistry`: a two-high block (property half) with a block entity in the lower
  half; unbreakable by players, blast-proof, immovable by pistons, no loot table; the entity syncs its display fields to
  clients and never holds stacks; a silent replacement of the block keeps the record and the block is put back; a block
  with no record is kept for an admin and logged once.
- `GraveInventoryMask`, `VanillaInventoryMask`, `PositionedItemStack`: capture is two-phase (report copies, then
  clear); the restore never deletes (it keeps what does not fit); tags and model data are gone.
- `GravesApi`: queries by id, cell, owner and radius; events (created, fresh ended, removed, tick, stack captured);
  replaceable callbacks (root check, XP function, last ground, killer detector, leftover sink, admin drop), each with
  a safe default inside the module.
- `ServerPlayerMixin`: keeps the last obelisk id of a player; the compass and the teleport invulnerability are gone.
- `ServerLevelMixin` (mayInteract): players may always interact with the obelisk, other entities may not.
- `EndPlatformFeatureMixin`: spares the obelisk (both halves are one block).
- `OutputSlot`: unchanged in behaviour (take-only slots).
- `Grave` (run 2): `readNbt` checks the record version (a newer or nonsense version and a state nobody knows are refused, and the
  manager keeps the raw record instead of serving it), `snapshot` and `reportTaken` tell what left a record; the owner's restore
  reports its takes too.
- `GraveManager` (run 2): the per-second pass is guarded record by record (a listener that throws for one record stops nothing
  behind it); the FRESH time is also checked on the first tick after a chunk with the record loads (`ServerChunkEvents.CHUNK_LOAD`
  marks it); `checkFresh` is public; the end of FRESH sends the block entity's data again (the clients carve and light the obelisk by
  its state) and a throwing FRESH_ENDED listener cannot undo that.
- `GraveMenu` (run 2): every click is wrapped, and what left the record because of it is reported (`GraveStackTakenEvent`).
- `GraveBlock` and `GravesRegistry` (run 2): the voxel shapes follow the models (a plinth and a shaft below, a shaft and a stepped
  tip above) and the block does not occlude its neighbours' faces.
- `GravesApi.adminDrop` (run 2): a drop callback that throws is caught and the stack is dropped plainly (the record is gone by then).
- `GravesApi` and `GraveUtils` (run 2): `getLastGraveOf(player)` (the record of the latest death, from the id kept in the player's
  data) and `wouldCreateGrave(player)` (the checks of `createGrave` without touching the player; the main mod asks it before it
  moves a player out of the void).

## Added

- `GraveSettings`, `GravePlacement`, `GraveMenu`, `GraveView` (the chest-like take-only view, 9x6 layout), the events
  `GraveCreatedEvent`, `GraveFreshEndedEvent`, `GraveRemovedEvent`, `GraveTickEvent`, `GraveStackCapturedEvent`,
  `GraveState`, `GraveRemoval`, `PlayerListMixin` (the respawn sweep before vanilla removes the old player).
- The use gestures on a `UseBlockCallback` (both halves): owner = restore, owner sneaking and everyone else = view.
- Block tags `veldar_graves:replaceable` and `veldar_graves:unreplaceable` (portals, bedrock, End gateway, barriers...).
- Lang files `ru_ru.json` and `en_us.json` with the same Russian values (the module's own keys only).
- Run 2: `GraveStackTakenEvent` (a take by a click or by the owner's restore, with the count), `ServerGamePacketListenerImplMixin`
  (the use of an obelisk is exempt from `MinecraftServer.isUnderSpawnProtection` in `handleUseItemOn`: on a dedicated server with
  spawn-protection above 0 and an operator listed, nobody else could open an obelisk near the world spawn; breaking and placing stay
  protected), the block tags `minecraft:dragon_immune`, `minecraft:wither_immune` and `minecraft:blocks_motion_no_leaves` (the
  heightmaps, so rain and the surface see the obelisk), the block's textures and models of our own (a stone obelisk).
- This file, `NOTICE`, `LICENSE` (LGPL-3.0, unchanged) and `COPYING-GPL-3.0.txt`, packed in the jar root.
