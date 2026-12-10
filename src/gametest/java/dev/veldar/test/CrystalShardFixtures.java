package dev.veldar.test;

import java.util.List;

import net.fabricmc.api.ModInitializer;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;

import dev.veldar.Veldar;

/** Supplies the world's stable item IDs on the standalone station branch. */
public final class CrystalShardFixtures implements ModInitializer {
	static final List<String> KINDS = List.of("jacinth", "serpentine", "rock_crystal", "morion", "amber");

	@Override
	public void onInitialize() {
		for (String kind : KINDS) {
			var id = Veldar.id(kind + "_shard");
			if (BuiltInRegistries.ITEM.get(id).isEmpty()) {
				var key = ResourceKey.create(Registries.ITEM, id);
				Registry.register(BuiltInRegistries.ITEM, key, new Item(new Item.Properties().setId(key)));
			}
		}
	}
}
