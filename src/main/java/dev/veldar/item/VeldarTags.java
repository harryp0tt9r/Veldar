package dev.veldar.item;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

import dev.veldar.Veldar;

public final class VeldarTags {
	// Frameable items (0.1 stand-in for the forge's «оправа»): EMPTY, EMPTY / EMPTY, EMPTY, DORMANT
	public static final TagKey<Item> FRAME_TWO = TagKey.create(Registries.ITEM, Veldar.id("frame/two_sockets"));
	public static final TagKey<Item> FRAME_THREE = TagKey.create(Registries.ITEM, Veldar.id("frame/three_sockets"));

	private VeldarTags() {
	}
}
