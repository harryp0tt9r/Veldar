package dev.veldar.crystal;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import dev.veldar.Veldar;
import dev.veldar.item.EtherConsumableItem;

public enum CrystalKind {
	JACINTH("jacinth", MapColor.COLOR_RED, 8),
	SERPENTINE("serpentine", MapColor.COLOR_GREEN, 4),
	ROCK_CRYSTAL("rock_crystal", MapColor.QUARTZ, 4),
	MORION("morion", MapColor.COLOR_BLACK, 4),
	AMBER("amber", MapColor.COLOR_ORANGE, 4);

	private final Block druse;
	private final BlockItem druseItem;
	private final Item shard;

	CrystalKind(String name, MapColor mapColor, int ether) {
		ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, Veldar.id(name + "_druse"));
		druse = Registry.register(BuiltInRegistries.BLOCK, blockKey, new AmethystClusterBlock(7, 3,
			BlockBehaviour.Properties.of().setId(blockKey).mapColor(mapColor).strength(1.5F)
				.sound(SoundType.AMETHYST_CLUSTER).noOcclusion().lightLevel(state -> 4)
				.pushReaction(PushReaction.POPPED).postProcess((state, level, pos) -> pos)));
		ResourceKey<Item> druseKey = ResourceKey.create(Registries.ITEM, blockKey.identifier());
		druseItem = Registry.register(BuiltInRegistries.ITEM, druseKey,
			new BlockItem(druse, new Item.Properties().setId(druseKey).useBlockDescriptionPrefix()));
		ResourceKey<Item> shardKey = ResourceKey.create(Registries.ITEM, Veldar.id(name + "_shard"));
		shard = Registry.register(BuiltInRegistries.ITEM, shardKey,
			EtherConsumableItem.shard(new Item.Properties().setId(shardKey), ether));
	}

	public Block druse() {
		return druse;
	}

	public BlockItem druseItem() {
		return druseItem;
	}

	public Item shard() {
		return shard;
	}

	public static boolean isShard(Item item) {
		for (CrystalKind kind : values()) {
			if (kind.shard == item) return true;
		}
		return false;
	}

	public static void init() {
	}
}
