/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.registry;

import eu.pb4.graves.GraveSettings;
import eu.pb4.graves.GravesMod;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import java.util.function.Function;

public interface GravesRegistry {
    /**
     * The obelisk, a real 2-high block (the lower half holds the block entity). Unbreakable in survival (hardness -1),
     * blast-proof, immovable by pistons, no loot table. Its model is not a full cube (a plinth, a shaft, a stepped tip), so it
     * does not occlude the faces of its neighbours.
     */
    GraveBlock GRAVE_BLOCK = register("death_obelisk", BlockBehaviour.Properties.of()
            .mapColor(MapColor.STONE).sound(SoundType.STONE).strength(-1.0F, 3_600_000F).noLootTable().noOcclusion()
            .pushReaction(PushReaction.IMMOVEABLE).lightLevel(state -> GraveSettings.obelisk.lightLevel), GraveBlock::new);

    static <T extends Block> T register(String path, BlockBehaviour.Properties settings, Function<BlockBehaviour.Properties, T> function) {
        var id = GravesMod.id(path);
        var key = ResourceKey.create(Registries.BLOCK, id);
        settings.setId(key);
        var value = function.apply(settings);
        Registry.register(BuiltInRegistries.BLOCK, id, value);
        return value;
    }

    static void register() {
        GraveBlockEntity.BLOCK_ENTITY_TYPE = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, GravesMod.id("death_obelisk"),
                FabricBlockEntityTypeBuilder.create(GraveBlockEntity::new, GRAVE_BLOCK).build());
    }
}
