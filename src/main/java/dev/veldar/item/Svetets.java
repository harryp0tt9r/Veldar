package dev.veldar.item;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

import dev.veldar.Veldar;

public enum Svetets {
	JACINTH("jacinth", MapColor.COLOR_RED),
	SERPENTINE("serpentine", MapColor.COLOR_GREEN),
	ROCK_CRYSTAL("rock_crystal", MapColor.QUARTZ),
	MORION("morion", MapColor.COLOR_BLACK),
	AMBER("amber", MapColor.COLOR_ORANGE);

	public static final TagKey<Block> BLOCKS = TagKey.create(Registries.BLOCK, Veldar.id("svetets"));

	private final Block block;
	private final BlockItem item;

	Svetets(String crystal, MapColor mapColor) {
		var id = Veldar.id(crystal + "_svetets");
		ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, id);
		block = Registry.register(BuiltInRegistries.BLOCK, blockKey, new Block(BlockBehaviour.Properties.of()
			.setId(blockKey).mapColor(mapColor).strength(0.5F).sound(SoundType.METAL).lightLevel(state -> 15)));
		ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id);
		item = Registry.register(BuiltInRegistries.ITEM, itemKey,
			new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));
	}

	public static void init() {
	}

	public Block block() {
		return block;
	}

	public BlockItem item() {
		return item;
	}
}
