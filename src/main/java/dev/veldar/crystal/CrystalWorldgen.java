package dev.veldar.crystal;

import java.util.function.Predicate;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.GenerationStep;

import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectionContext;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;

import dev.veldar.Veldar;

public final class CrystalWorldgen {
	private CrystalWorldgen() {
	}

	public static void init() {
		Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, Veldar.id("crystal_location"), CrystalLocation.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, Veldar.id("crystal_outcrop"), CrystalOutcrop.CODEC);

		var nether = BiomeSelectors.tag(BiomeTags.IS_NETHER);
		var jacinthHome = BiomeSelectors.tag(biomeTag("jacinth_home"));
		add("jacinth_home", nether.and(jacinthHome));
		add("jacinth_sparse", nether.and(jacinthHome.negate()));
		add("jacinth_geode", nether, GenerationStep.Decoration.LOCAL_MODIFICATIONS);

		var overworld = BiomeSelectors.tag(BiomeTags.IS_OVERWORLD);
		add("serpentine_boulder", overworld.and(BiomeSelectors.tag(BiomeTags.HAS_PILLAGER_OUTPOST)),
			GenerationStep.Decoration.LOCAL_MODIFICATIONS);
		var highlands = BiomeSelectors.tag(biomeTag("rock_crystal_home"));
		add("rock_crystal_highlands", overworld.and(highlands));
		add("rock_crystal_caves", overworld);
		add("rock_crystal_geode", overworld, GenerationStep.Decoration.LOCAL_MODIFICATIONS);

		var deepDark = BiomeSelectors.includeByKey(Biomes.DEEP_DARK);
		add("morion_home", overworld.and(deepDark));
		add("morion_geode", overworld, GenerationStep.Decoration.LOCAL_MODIFICATIONS);
		add("morion_sparse", overworld.and(deepDark.negate()));

		var lushCaves = BiomeSelectors.includeByKey(Biomes.LUSH_CAVES);
		add("amber_lush", overworld.and(lushCaves));
		add("amber_tropical", overworld);
		add("amber_forest", overworld);
	}

	private static TagKey<Biome> biomeTag(String name) {
		return TagKey.create(Registries.BIOME, Veldar.id(name));
	}

	private static void add(String name, Predicate<BiomeSelectionContext> biomes) {
		// Mount druses after sculk, springs and other cave features have changed their supports.
		add(name, biomes, GenerationStep.Decoration.TOP_LAYER_MODIFICATION);
	}

	private static void add(String name, Predicate<BiomeSelectionContext> biomes, GenerationStep.Decoration step) {
		BiomeModifications.addFeature(biomes, step,
			ResourceKey.create(Registries.PLACED_FEATURE, Veldar.id(name)));
	}
}
