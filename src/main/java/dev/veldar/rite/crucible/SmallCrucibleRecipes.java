package dev.veldar.rite.crucible;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import net.fabricmc.fabric.api.resource.v1.DataResourceLoader;

import dev.veldar.Veldar;

final class SmallCrucibleRecipes extends SimplePreparableReloadListener<Map<Identifier, SmallCrucibleRecipe>> {
	private static final FileToIdConverter FILES = FileToIdConverter.json("small_crucible");
	private static volatile Map<Identifier, SmallCrucibleRecipe> recipes = Map.of();
	private final HolderLookup.Provider registries;

	private SmallCrucibleRecipes(HolderLookup.Provider registries) {
		this.registries = registries;
	}

	static void register() {
		DataResourceLoader.get().registerReloadListener(Veldar.id("small_crucible"), SmallCrucibleRecipes::new);
	}

	static Map<Identifier, SmallCrucibleRecipe> current() {
		return recipes;
	}

	@Override
	protected Map<Identifier, SmallCrucibleRecipe> prepare(ResourceManager manager, ProfilerFiller profiler) {
		var ops = registries.createSerializationContext(JsonOps.INSTANCE);
		Map<Identifier, SmallCrucibleRecipe> next = new TreeMap<>();
		FILES.listMatchingResources(manager).forEach((file, resource) -> {
			try (BufferedReader reader = resource.openAsReader()) {
				var recipe = SmallCrucibleRecipe.CODEC.parse(ops, JsonParser.parseReader(reader)).getOrThrow();
				next.put(FILES.fileToId(file), recipe);
			} catch (IOException | RuntimeException error) {
				throw new IllegalArgumentException("Invalid small crucible recipe " + file, error);
			}
		});
		return Collections.unmodifiableMap(next);
	}

	@Override
	protected void apply(Map<Identifier, SmallCrucibleRecipe> next, ResourceManager manager, ProfilerFiller profiler) {
		recipes = next;
	}
}
