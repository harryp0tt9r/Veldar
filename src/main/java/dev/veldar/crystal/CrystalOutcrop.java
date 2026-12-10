package dev.veldar.crystal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;

/** Places a small group of druses on exposed stone within the chunk being decorated. */
public record CrystalOutcrop(BlockState druse, TagKey<Block> support, int minY, int maxY,
							int minDepth, boolean surfaceBiome, Optional<BlockState> boulder) implements Feature {
	public static final MapCodec<CrystalOutcrop> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
		BlockState.CODEC.fieldOf("druse").forGetter(CrystalOutcrop::druse),
		TagKey.codec(Registries.BLOCK).fieldOf("support").forGetter(CrystalOutcrop::support),
		Codec.INT.optionalFieldOf("min_y", Integer.MIN_VALUE).forGetter(CrystalOutcrop::minY),
		Codec.INT.optionalFieldOf("max_y", Integer.MAX_VALUE).forGetter(CrystalOutcrop::maxY),
		Codec.intRange(0, 64).optionalFieldOf("min_depth", 0).forGetter(CrystalOutcrop::minDepth),
		Codec.BOOL.optionalFieldOf("surface_biome", false).forGetter(CrystalOutcrop::surfaceBiome),
		BlockState.CODEC.optionalFieldOf("boulder").forGetter(CrystalOutcrop::boulder)
	).apply(instance, CrystalOutcrop::new));

	private static final int RADIUS = 3;
	private static final int MIN_DRUSES = 3;
	private static final int MAX_DRUSES = 6;
	private static final Direction[] DIRECTIONS = Direction.values();

	@Override
	public MapCodec<CrystalOutcrop> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		if (boulder.isPresent()) return placeOnBoulder(level, origin, boulder.get());
		ChunkPos chunk = ChunkPos.containing(origin);
		Holder<Biome> originBiome = biomeAt(level, origin);
		int target = random.nextIntBetweenInclusive(MIN_DRUSES, MAX_DRUSES);
		int clusterAttempts = 0;
		for (int probe = 0; probe < 8; probe++) {
			int x = probe == 0 ? origin.getX() : chunk.getBlockX(random.nextInt(16));
			int z = probe == 0 ? origin.getZ() : chunk.getBlockZ(random.nextInt(16));
			for (int step = 0; step <= 24; step++) {
				int dy = (step + 1) / 2 * (step % 2 == 0 ? 1 : -1);
				BlockPos center = new BlockPos(x, origin.getY() + dy, z);
				if (!canPlaceAt(level, chunk, originBiome, center)) continue;
				BlockState root = mount(level, random, center);
				if (root == null) continue;
				if (++clusterAttempts > 4) return false;
				Map<BlockPos, BlockState> cluster = collectCluster(level, chunk, originBiome, random, center, root, target);
				if (cluster.size() < MIN_DRUSES) continue;
				cluster.forEach((pos, state) -> setBlock(level, pos, state));
				return true;
			}
		}
		return false;
	}

	private Map<BlockPos, BlockState> collectCluster(WorldGenLevel level, ChunkPos chunk, Holder<Biome> originBiome,
												   RandomSource random, BlockPos center, BlockState root, int target) {
		Map<BlockPos, BlockState> cluster = new LinkedHashMap<>();
		cluster.put(center, root);
		for (int attempt = 0; attempt < 96 && cluster.size() < target; attempt++) {
			BlockPos pos = center.offset(random.nextIntBetweenInclusive(-RADIUS, RADIUS),
				random.nextIntBetweenInclusive(-RADIUS, RADIUS), random.nextIntBetweenInclusive(-RADIUS, RADIUS));
			if (!canPlaceAt(level, chunk, originBiome, pos) || cluster.containsKey(pos)) continue;
			BlockState state = mount(level, random, pos);
			if (state != null) cluster.put(pos, state);
		}
		return cluster;
	}

	private Holder<Biome> biomeAt(WorldGenLevel level, BlockPos pos) {
		return level.getBiome(surfaceBiome ? CrystalLocation.surfacePosition(level, pos) : pos);
	}

	private boolean canPlaceAt(WorldGenLevel level, ChunkPos chunk, Holder<Biome> originBiome, BlockPos pos) {
		int y = pos.getY();
		return chunk.contains(pos) && y >= minY && y <= maxY && !level.isOutsideBuildHeight(pos)
			&& level.isEmptyBlock(pos) && originBiome.equals(biomeAt(level, pos))
			&& (minDepth == 0 || y <= level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, pos.getX(), pos.getZ()) - minDepth);
	}

	private BlockState mount(WorldGenLevel level, RandomSource random, BlockPos pos) {
		int offset = random.nextInt(DIRECTIONS.length);
		for (int i = 0; i < DIRECTIONS.length; i++) {
			Direction facing = DIRECTIONS[(i + offset) % DIRECTIONS.length];
			if (!level.getBlockState(pos.relative(facing.getOpposite())).is(support)) continue;
			BlockState state = druse.setValue(AmethystClusterBlock.FACING, facing);
			if (state.canSurvive(level, pos)) return state;
		}
		return null;
	}

	private boolean placeOnBoulder(WorldGenLevel level, BlockPos origin, BlockState rock) {
		ChunkPos chunk = ChunkPos.containing(origin);
		Holder<Biome> originBiome = biomeAt(level, origin);
		if (!canPlaceAt(level, chunk, originBiome, origin) || !level.getBlockState(origin.below()).is(support)) return false;
		Map<BlockPos, BlockState> cluster = new LinkedHashMap<>();
		for (Direction facing : DIRECTIONS) {
			if (facing == Direction.DOWN) continue;
			BlockPos pos = origin.relative(facing);
			if (canPlaceAt(level, chunk, originBiome, pos)) cluster.put(pos, druse.setValue(AmethystClusterBlock.FACING, facing));
		}
		if (cluster.size() < MIN_DRUSES) return false;
		setBlock(level, origin, rock);
		cluster.forEach((pos, state) -> setBlock(level, pos, state));
		return true;
	}
}
