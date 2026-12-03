package dev.veldar.item;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import dev.veldar.Veldar;

public final class VeldarBlocks {
	public static final ResourceKey<Block> LAST_HEARTH_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("last_hearth"));

	/**
	 * Lodestone look and feel, but no requiresCorrectToolForDrops (a hand break never loses the artifact), resistance
	 * 3.6M against TNT, creepers, beds and anchors, immovable by pistons. Pickaxe, wither and dragon rules are in tags.
	 */
	public static final Block LAST_HEARTH = Registry.register(BuiltInRegistries.BLOCK, LAST_HEARTH_KEY,
		new HearthBlock(BlockBehaviour.Properties.of().setId(LAST_HEARTH_KEY).mapColor(MapColor.METAL)
			.strength(3.5F, 3_600_000F).sound(SoundType.LODESTONE).pushReaction(PushReaction.IMMOVEABLE)));

	private VeldarBlocks() {
	}

	// Loads the class, registering the blocks
	public static void init() {
	}
}
