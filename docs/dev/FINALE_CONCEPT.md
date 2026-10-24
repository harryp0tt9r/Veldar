# Finale concept: technical notes

Source: [../FINALE_CONCEPT.md](../FINALE_CONCEPT.md) (idea only, not in ROADMAP). Research 23.10.2026. Step costs and game rules live there; not repeated here.

## Dimension

- Fully data-driven in the mod jar: `data/veldar/dimension/<id>.json`, separate `dimension_type`, `worldgen/noise_settings`, biomes, `biome_source` (`fixed` or `multi_noise`). Use the `veldar:` namespace so a future vanilla Sift id never collides.
- 26.x field churn: `dimension_type` uses `skybox`, `cardinal_light`, `has_fixed_time`, `attributes`, `default_clock`, `timelines` (`effects`, `fixed_time`, `natural` removed in 25w45a). 26.3: `surface_rule` became `material_rule`, `size_horizontal/vertical` and `ore_veins_enabled` removed, configured features moved to `worldgen/feature`. 26.4 drafts: `default_block` gone, `interpolated` renamed `upscale`. Write the JSON late and re-check on every bump.
- Fabric API has no dimension-creation API (`fabric-dimensions-v1` on 26.3 exposes only an attributes event). Travel: `ServerPlayer.teleportTo(ServerLevel, x, y, z, Set.of(), yRot, xRot, boolean)`, already used in our gametests.
- Java to write: rite trigger on the Алатырь frame (reuse the Gornilo rite service), idempotent arrival platform, per-player return anchor, server and player state in persistent data, death-in-dimension line.
- Adding a datapack dimension to a live world works; removing it can strand players (MC-227131). Backup first.

## Candidates and licenses

| Library | License | 26.3 | Use |
|---|---|---|---|
| Tectonic | MIT | yes | copy density functions for island shape, keep notice |
| Lithostitched | MIT | yes | dependency: guaranteed jigsaw pieces, pool injection |
| Worldgen Devtools | MIT | yes | dev only (`/resetchunks`), never on the real world |
| Misode generators | MIT | up to 26.2 | JSON editor, hand-fix 26.3 fields |
| Towns and Towers | CC BY-NC-SA 4.0 | yes | optional, separate pack with credit |
| Blabber | LGPL-3.0-or-later | no (26.1.2 newest) | fallback dialogue UI, separate jar only |
| Easy NPC | MIT (code) | yes | rejected: client+server install, in-game authoring |
| Qwen3-TTS (+ MLX port) | Apache-2.0 | n/a | local Russian TTS, quality untested |
| Silero v5_6_ru | CC BY-NC-SA 4.0 | n/a | Russian TTS, non-commercial |

Rejected: Lost Cities (modern look), Aether, Deeper and Darker (no 26.x Fabric, AGPL), Undergarden, Blue Skies (ARR), CTOV (ND), Moog's Voyager .nbt (ARR), Terralith, Structory (Stardust license).

## City

- Jigsaw template pools referencing `minecraft:village/plains/houses/...` by id (no copies), processor lists for reskin, 8-15 own landmark NBTs. Structure block saves max 48x48x48, stitch larger pieces. `size` 0-20, `max_distance_from_center` about 128, so about 256x256 per structure.
- One city per island. Placement: fixed `structure_set` vs Java placement at known coords (the city must be findable from the arrival point). Open.
- Phased city (healing progress): swap pieces or place overlays by phase. Open.

## Dialogue

- Vanilla dialogs in 26.3: `ClientboundShowDialogPacket(Holder<Dialog>)`, `ServerboundCustomClickActionPacket(Identifier, Optional<Tag>)`. `MinecraftServer.handleCustomClickAction` only logs, so mixin into `ServerCommonPacketListenerImpl.handleCustomClickAction` (has the player). No Fabric API event in 0.162.0+26.3.
- Payload is untrusted NBT: the server keeps the node per player and reads the payload only as a choice index.
- Send inline `Holder.direct` dialogs built per player state to avoid the synced registry reload limit.
- Story data `data/veldar/story/<npc>.json`: nodes, text keys, choices, `requires`, `sets`, `voice`, `quest`; reload listener.
- NPC: `Mannequin` with `profile`, tag `veldar_npc:<id>`, Fabric `UseEntityCallback`.
- Quests: advancements plus a flag map. Votes: `multi_action` dialog as ballot, tally server-side.

## Voice

- `assets/veldar/sounds/voice/<npc>/<line>.ogg`, `sounds.json` with `stream: true`, mono, category `voice`, `subtitle` keys for barks. One malformed entry voids the file. Pack limit 250 MiB.
- Pipeline script: text, TTS or recording, mono Vorbis about 48 kbps, generated `sounds.json` and lang keys. Play from the choice handler on the server.

## Open checks

1. Throwaway dimension JSON on 26.3 via `/execute in` to confirm field names.
2. Inline `Holder.direct` dialog over the wire (gametest).
3. `pause=false` and `can_close_with_escape` behaviour.
4. Item-body portrait with a custom item model.
5. Russian quality: Qwen3-TTS vs Silero.
6. Blabber 26.3 build status.
7. `piglins_zombify` toggle on a live world (open canon item).
8. Loom 1.17 (Fabric 26.3 post) vs 1.18 (our skill).
9. Sift after the first 2027 snapshot; `minecraft:mod_list` payload in 26.4 is unverified.
