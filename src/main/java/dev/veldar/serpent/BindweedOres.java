package dev.veldar.serpent;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.resource.v1.DataResourceLoader;

import dev.veldar.Veldar;

final class BindweedOres {
	private static final Identifier FILE = Veldar.id("vyun/ores.json");
	private record Table(Map<String, Ore> ores, Map<Block, Map.Entry<String, Ore>> byBlock) {
		static final Table EMPTY = new Table(Map.of(), Map.of());

		static Table of(Map<String, Ore> ores) {
			Map<Block, Map.Entry<String, Ore>> byBlock = new HashMap<>();
			ores.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
				for (Identifier id : entry.getValue().blocks()) {
					BuiltInRegistries.BLOCK.getOptional(id).ifPresent(block -> byBlock.putIfAbsent(block, entry));
				}
			});
			return new Table(Map.copyOf(ores), Map.copyOf(byBlock));
		}
	}

	private static volatile Table table = Table.EMPTY;

	record Ore(List<Identifier> items, List<Identifier> blocks, String tier, boolean known, int value) {
		static final Codec<Ore> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Identifier.CODEC.listOf().fieldOf("items").forGetter(Ore::items),
			Identifier.CODEC.listOf().fieldOf("blocks").forGetter(Ore::blocks),
			Codec.STRING.fieldOf("tier").forGetter(Ore::tier),
			Codec.BOOL.optionalFieldOf("known", false).forGetter(Ore::known),
			Codec.intRange(0, 100).optionalFieldOf("value", 0).forGetter(Ore::value)
		).apply(instance, Ore::new));

		boolean matches(BlockState block) {
			return blocks.contains(BuiltInRegistries.BLOCK.getKey(block.getBlock()));
		}
	}

	static void init() {
		DataResourceLoader.get().registerReloadListener(Veldar.id("bindweed_ores"), (ResourceManagerReloadListener) BindweedOres::load);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> table = Table.EMPTY);
	}

	private static void load(ResourceManager manager) {
		var resources = manager.getResourceStack(FILE).reversed();
		if (resources.isEmpty()) table = Table.EMPTY;
		for (var resource : resources) {
			try (BufferedReader reader = resource.openAsReader()) {
				var decoded = Codec.unboundedMap(Codec.STRING, Ore.CODEC).parse(JsonOps.INSTANCE, JsonParser.parseReader(reader));
				if (decoded.isSuccess()) {
					table = Table.of(decoded.getOrThrow());
					return;
				}
				decoded.ifError(error -> Veldar.LOGGER.error("[Veldar] таблица руд Вьюна {}: {}", FILE, error.message()));
			} catch (IOException | JsonParseException | IllegalStateException e) {
				Veldar.LOGGER.error("[Veldar] таблица руд Вьюна {} не прочитана", FILE, e);
			}
		}
	}

	static Map<String, Ore> all() {
		return table.ores();
	}

	static Map<Block, Ore> matching(Predicate<Map.Entry<String, Ore>> accepts) {
		Map<Block, Ore> result = new HashMap<>();
		table.byBlock().forEach((block, entry) -> {
			if (accepts.test(entry)) result.put(block, entry.getValue());
		});
		return result;
	}

	static @Nullable String oreFor(ItemStack item, Map<String, Ore> snapshot) {
		if (item.isEmpty()) return null;
		Identifier id = BuiltInRegistries.ITEM.getKey(item.getItem());
		for (var entry : snapshot.entrySet()) {
			if (entry.getValue().items().contains(id)) return entry.getKey();
		}
		return null;
	}
}
