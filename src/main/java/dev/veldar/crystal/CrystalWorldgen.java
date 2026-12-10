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
		Registry.register(BuiltInRegistries.FEATURE_TYPE, Veldar.id("crystal_outcrop"), CrystalOutcrop.CODEC);

		var nether = BiomeSelectors.tag(BiomeTags.IS_NETHER);
		var jacinthHome = BiomeSelectors.tag(biomeTag("jacinth_home"));
		add("jacinth_home", nether.and(jacinthHome));
		add("jacinth_sparse", nether.and(jacinthHome.negate()));

		var overworld = BiomeSelectors.tag(BiomeTags.IS_OVERWORLD);
		add("serpentine_boulder", overworld.and(BiomeSelectors.tag(BiomeTags.HAS_PILLAGER_OUTPOST)));
		var highlands = BiomeSelectors.tag(biomeTag("rock_crystal_home"));
		add("rock_crystal_highlands", overworld.and(highlands));
		add("rock_crystal_caves", overworld);

		var deepDark = BiomeSelectors.includeByKey(Biomes.DEEP_DARK);
		add("morion_home", deepDark);
		add("morion_sparse", overworld.and(deepDark.negate()));

		var lushCaves = BiomeSelectors.includeByKey(Biomes.LUSH_CAVES);
		var tropical = BiomeSelectors.tag(biomeTag("amber_tropical"));
		var forest = BiomeSelectors.tag(BiomeTags.IS_FOREST).or(BiomeSelectors.tag(BiomeTags.IS_TAIGA));
		add("amber_lush", lushCaves);
		add("amber_tropical", overworld.and(tropical));
		add("amber_forest", overworld.and(forest).and(tropical.negate()));
	}

	private static TagKey<Biome> biomeTag(String name) {
		return TagKey.create(Registries.BIOME, Veldar.id(name));
	}

	private static void add(String name, Predicate<BiomeSelectionContext> biomes) {
		BiomeModifications.addFeature(biomes, GenerationStep.Decoration.UNDERGROUND_DECORATION,
			ResourceKey.create(Registries.PLACED_FEATURE, Veldar.id(name)));
	}
}
