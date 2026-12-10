package dev.veldar.crystal;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;

record CrystalLocation(ResourceKey<Level> dimension, int minY, Optional<TagKey<Biome>> surfaceBiome,
                       Optional<TagKey<Biome>> excludedSurfaceBiome) implements PlacementFilter {
	static final MapCodec<CrystalLocation> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
		ResourceKey.codec(Registries.DIMENSION).fieldOf("dimension").forGetter(CrystalLocation::dimension),
		Codec.INT.optionalFieldOf("min_y", Integer.MIN_VALUE).forGetter(CrystalLocation::minY),
		TagKey.codec(Registries.BIOME).optionalFieldOf("surface_biome").forGetter(CrystalLocation::surfaceBiome),
		TagKey.codec(Registries.BIOME).optionalFieldOf("excluded_surface_biome").forGetter(CrystalLocation::excludedSurfaceBiome)
	).apply(instance, CrystalLocation::new));

	@Override
	public MapCodec<CrystalLocation> codec() {
		return CODEC;
	}

	@Override
	public boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos pos) {
		WorldGenLevel level = context.getLevel();
		if (pos.getY() < minY || !level.getLevel().dimension().equals(dimension)) return false;
		if (surfaceBiome.isEmpty() && excludedSurfaceBiome.isEmpty()) return true;
		var biome = level.getBiome(surfacePosition(level, pos));
		return surfaceBiome.map(biome::is).orElse(true) && excludedSurfaceBiome.map(tag -> !biome.is(tag)).orElse(true);
	}

	static BlockPos surfacePosition(WorldGenLevel level, BlockPos pos) {
		return pos.atY(level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, pos.getX(), pos.getZ()) - 1);
	}
}
