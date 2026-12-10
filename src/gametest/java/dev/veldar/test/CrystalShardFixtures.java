package dev.veldar.test;

import java.util.List;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import net.minecraft.core.registries.BuiltInRegistries;

import dev.veldar.Veldar;

/** Verifies the world module's IDs before the test server runs any of the station recipes. */
public final class CrystalShardFixtures implements ModInitializer {
	private static final List<String> KINDS = List.of("jacinth", "serpentine", "rock_crystal", "morion", "amber");

	@Override
	public void onInitialize() {
		ServerLifecycleEvents.SERVER_STARTING.register(server -> {
			for (String kind : KINDS) {
				var id = Veldar.id(kind + "_shard");
				if (BuiltInRegistries.ITEM.get(id).isEmpty()) {
					throw new IllegalStateException("Missing world shard " + id);
				}
			}
		});
	}
}
